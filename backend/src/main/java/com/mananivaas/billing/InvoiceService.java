package com.mananivaas.billing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.audit.AuditService;
import com.mananivaas.billing.InvoiceParts.BillingRun;
import com.mananivaas.billing.InvoiceParts.InvoiceAdjustment;
import com.mananivaas.billing.InvoiceParts.InvoiceItem;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.idempotency.IdempotencyService;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.persistence.TenantLocks;
import com.mananivaas.common.sequence.DocumentNumbers;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.tenancy.Flat;
import com.mananivaas.tenancy.FlatLabels;
import com.mananivaas.tenancy.FlatRepository;
import com.mananivaas.tenancy.FlatScope;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Invoice preview/generation, arrears conversion, adjustments and invoice queries.
 *
 * <p>Duplicate protection is layered: Idempotency-Key replay, a per-society advisory lock around
 * generation, a skip of flats already billed for the period, and the unique constraint
 * (tenant, flat, period, type) in the database.
 */
@Service
public class InvoiceService {
    private static final Map<String, String> SORT = Map.of("dueDate", "dueDate", "period", "period", "number", "number");

    public record PeriodRequest(@NotNull LocalDate period) {
    }

    public enum RowStatus { NEW, ALREADY_ISSUED, ERROR }

    public record PreviewRow(UUID flatId, String flatLabel, BigDecimal amount, LocalDate dueDate, String responsibleName,
                             RowStatus status, String error) {
    }

    public record PreviewResponse(LocalDate period, BillingRuleService.RuleResponse rule, int newCount, BigDecimal newTotal,
                                  int alreadyIssuedCount, int errorCount, int withoutResponsibleCount, List<PreviewRow> rows) {
    }

    public record GenerateResponse(UUID runId, LocalDate period, int invoicesCreated, int alreadyIssued, BigDecimal totalAmount) {
    }

    public record ArrearsResponse(int invoicesCreated, int skipped, BigDecimal totalAmount) {
    }

    public record AdjustmentRequest(@NotNull BigDecimal amount, @NotBlank @Size(max = 500) String reason) {
    }

    public record InvoiceSummary(UUID id, String number, UUID flatId, String flatLabel, LocalDate period, Invoice.Type type,
                                 LocalDate issueDate, LocalDate dueDate, BigDecimal total, BigDecimal adjustmentsTotal,
                                 BigDecimal paidTotal, BigDecimal outstanding, Invoice.Status status) {
    }

    public record ItemView(String descriptionKey, BigDecimal amount) {
    }

    public record AdjustmentView(UUID id, BigDecimal amount, String reason, String approvedByName, Instant createdAt) {
    }

    public record AllocationView(UUID paymentId, String paymentNumber, BigDecimal amount, String status, LocalDate paidOn) {
    }

    public record InvoiceDetail(InvoiceSummary invoice, String ruleSnapshot, List<ItemView> items,
                                List<AdjustmentView> adjustments, List<AllocationView> allocations) {
    }

    private final InvoiceRepository invoices;
    private final InvoiceItemRepository items;
    private final InvoiceAdjustmentRepository adjustments;
    private final BillingRunRepository runs;
    private final BillingRuleService ruleService;
    private final FlatRepository flats;
    private final FlatLabels flatLabels;
    private final FlatScope flatScope;
    private final DocumentNumbers numbers;
    private final IdempotencyService idempotency;
    private final TenantLocks locks;
    private final TenantAccess access;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    public InvoiceService(InvoiceRepository invoices, InvoiceItemRepository items, InvoiceAdjustmentRepository adjustments,
                          BillingRunRepository runs, BillingRuleService ruleService, FlatRepository flats, FlatLabels flatLabels,
                          FlatScope flatScope, DocumentNumbers numbers, IdempotencyService idempotency, TenantLocks locks,
                          TenantAccess access, AuditService audit, JdbcTemplate jdbc, ObjectMapper json, Clock clock) {
        this.invoices = invoices;
        this.items = items;
        this.adjustments = adjustments;
        this.runs = runs;
        this.ruleService = ruleService;
        this.flats = flats;
        this.flatLabels = flatLabels;
        this.flatScope = flatScope;
        this.numbers = numbers;
        this.idempotency = idempotency;
        this.locks = locks;
        this.access = access;
        this.audit = audit;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    // ------------------------------------------------------------------ preview / generate

    @Transactional(readOnly = true)
    public PreviewResponse preview(UUID apartmentId, PeriodRequest req) {
        access.require(apartmentId, Permission.INVOICE_GENERATE);
        return plan(apartmentId, checkPeriod(req.period()));
    }

    @Transactional
    public GenerateResponse generate(UUID apartmentId, PeriodRequest req, String idempotencyKey) {
        TenantPrincipal actor = access.require(apartmentId, Permission.INVOICE_GENERATE);
        LocalDate period = checkPeriod(req.period());
        return idempotency.execute(apartmentId, "invoices.generate", idempotencyKey, req, GenerateResponse.class, () -> {
            locks.lock(apartmentId, "billing");
            PreviewResponse plan = plan(apartmentId, period);
            if (plan.errorCount() > 0) {
                throw ApiException.unprocessable("BILLING_PREVIEW_HAS_ERRORS",
                        plan.errorCount() + " flat(s) cannot be billed (e.g. missing area for an area-based rule)");
            }
            BillingRule rule = ruleService.ruleFor(apartmentId, period);
            Map<UUID, UUID> responsible = responsibleMemberships(apartmentId, period);
            Map<UUID, Flat> flatById = new HashMap<>();
            flats.findByApartmentId(apartmentId).forEach(f -> flatById.put(f.getId(), f));
            List<PreviewRow> toCreate = plan.rows().stream().filter(r -> r.status() == RowStatus.NEW).toList();
            BillingRun run = runs.save(new BillingRun(apartmentId, period, Invoice.Type.MAINTENANCE.name(), rule.getId(),
                    toCreate.size(), plan.newTotal(), actor.userId()));
            LocalDate issue = today();
            for (PreviewRow row : toCreate) {
                Flat flat = flatById.get(row.flatId());
                Invoice inv = invoices.save(new Invoice(apartmentId, row.flatId(), period, Invoice.Type.MAINTENANCE,
                        numbers.next(apartmentId, DocumentNumbers.Kind.INVOICE), issue, row.dueDate(), row.amount(),
                        snapshot(rule, flat), responsible.get(row.flatId()), run.getId(), actor.userId()));
                items.save(new InvoiceItem(apartmentId, inv.getId(), "invoice.item.maintenance", row.amount(), actor.userId()));
            }
            audit.record(apartmentId, "INVOICES_GENERATED", "BILLING_RUN", run.getId(), Map.of(
                    "period", period.toString(), "created", toCreate.size(), "skippedExisting", plan.alreadyIssuedCount(),
                    "total", plan.newTotal().toPlainString(), "ruleVersion", rule.getRuleVersion()));
            return new GenerateResponse(run.getId(), period, toCreate.size(), plan.alreadyIssuedCount(), plan.newTotal());
        });
    }

    private LocalDate checkPeriod(LocalDate period) {
        BillingPeriods.requirePeriodStart(period);
        LocalDate nextMonth = BillingPeriods.periodOf(today()).plusMonths(1);
        if (period.isAfter(nextMonth)) {
            throw ApiException.unprocessable("PERIOD_TOO_FAR_AHEAD", "Invoices can be generated at most one month ahead");
        }
        return period;
    }

    private PreviewResponse plan(UUID apartmentId, LocalDate period) {
        BillingRule rule = ruleService.ruleFor(apartmentId, period);
        List<Flat> active = flats.findByApartmentId(apartmentId).stream().filter(Flat::isActive).toList();
        Map<UUID, String> labels = flatLabels.labels(apartmentId, active.stream().map(Flat::getId).toList());
        Map<UUID, String> responsibleNames = responsibleNames(apartmentId, period);
        java.util.Set<UUID> billed = new java.util.HashSet<>();
        invoices.findByApartmentIdAndPeriodAndType(apartmentId, period, Invoice.Type.MAINTENANCE).forEach(i -> billed.add(i.getFlatId()));
        LocalDate due = BillingPeriods.dueDate(period, rule.getDueDay());

        List<PreviewRow> rows = new ArrayList<>();
        BigDecimal newTotal = Money.ZERO;
        int newCount = 0;
        int existing = 0;
        int errors = 0;
        int withoutResponsible = 0;
        for (Flat f : active) {
            String label = labels.get(f.getId());
            String who = responsibleNames.get(f.getId());
            if (billed.contains(f.getId())) {
                rows.add(new PreviewRow(f.getId(), label, null, due, who, RowStatus.ALREADY_ISSUED, null));
                existing++;
                continue;
            }
            BigDecimal amount = rule.chargeFor(f.getAreaSqft());
            if (amount == null || amount.signum() <= 0) {
                rows.add(new PreviewRow(f.getId(), label, null, due, who, RowStatus.ERROR, "FLAT_AREA_MISSING"));
                errors++;
                continue;
            }
            if (who == null) {
                withoutResponsible++;
            }
            rows.add(new PreviewRow(f.getId(), label, amount, due, who, RowStatus.NEW, null));
            newTotal = newTotal.add(amount);
            newCount++;
        }
        rows.sort(Comparator.comparing(PreviewRow::flatLabel, Comparator.nullsLast(Comparator.naturalOrder())));
        return new PreviewResponse(period, BillingRuleService.RuleResponse.of(rule), newCount, newTotal, existing, errors,
                withoutResponsible, rows);
    }

    private String snapshot(BillingRule rule, Flat flat) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("ruleId", rule.getId().toString());
        s.put("ruleVersion", rule.getRuleVersion());
        s.put("calculation", rule.getCalculation().name());
        s.put("amount", rule.getAmount() == null ? null : rule.getAmount().toPlainString());
        s.put("ratePerSqft", rule.getRatePerSqft() == null ? null : rule.getRatePerSqft().toPlainString());
        s.put("areaSqft", flat.getAreaSqft() == null ? null : flat.getAreaSqft().toPlainString());
        s.put("dueDay", rule.getDueDay());
        s.put("rounding", "HALF_UP");
        return write(s);
    }

    /** Open-ended billing-responsible occupant whose occupancy overlaps the period. */
    private Map<UUID, UUID> responsibleMemberships(UUID apartmentId, LocalDate period) {
        Map<UUID, UUID> out = new HashMap<>();
        jdbc.query("""
                SELECT fm.flat_id, fm.membership_id FROM flat_members fm
                WHERE fm.apartment_id = ? AND fm.billing_responsible
                  AND fm.start_date <= ? AND (fm.end_date IS NULL OR fm.end_date >= ?)
                """, rs -> {
            out.put(rs.getObject("flat_id", UUID.class), rs.getObject("membership_id", UUID.class));
        }, apartmentId, BillingPeriods.periodEnd(period), period);
        return out;
    }

    private Map<UUID, String> responsibleNames(UUID apartmentId, LocalDate period) {
        Map<UUID, String> out = new HashMap<>();
        jdbc.query("""
                SELECT fm.flat_id, u.full_name FROM flat_members fm
                JOIN memberships m ON m.apartment_id = fm.apartment_id AND m.id = fm.membership_id
                JOIN users u ON u.id = m.user_id
                WHERE fm.apartment_id = ? AND fm.billing_responsible
                  AND fm.start_date <= ? AND (fm.end_date IS NULL OR fm.end_date >= ?)
                """, rs -> {
            out.put(rs.getObject("flat_id", UUID.class), rs.getString("full_name"));
        }, apartmentId, BillingPeriods.periodEnd(period), period);
        return out;
    }

    // ------------------------------------------------------------------ arrears

    /**
     * Converts onboarding arrears (flat_opening_balances) into distinct ARREARS invoices, once each.
     * Naturally idempotent: converted balances are skipped.
     */
    @Transactional
    public ArrearsResponse convertOpeningBalances(UUID apartmentId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.INVOICE_GENERATE);
        locks.lock(apartmentId, "billing");
        List<Map<String, Object>> pending = jdbc.queryForList("""
                SELECT id, flat_id, amount, as_of_date FROM flat_opening_balances
                WHERE apartment_id = ? AND converted_invoice_id IS NULL ORDER BY as_of_date, id
                """, apartmentId);
        int created = 0;
        int skipped = 0;
        BigDecimal total = Money.ZERO;
        LocalDate issue = today();
        for (Map<String, Object> ob : pending) {
            UUID flatId = (UUID) ob.get("flat_id");
            LocalDate asOf = ((java.sql.Date) ob.get("as_of_date")).toLocalDate();
            LocalDate period = BillingPeriods.periodOf(asOf);
            BigDecimal amount = ((BigDecimal) ob.get("amount")).setScale(2);
            if (invoices.existsByApartmentIdAndFlatIdAndPeriodAndType(apartmentId, flatId, period, Invoice.Type.ARREARS)) {
                skipped++;
                continue;
            }
            Map<String, Object> snap = new LinkedHashMap<>();
            snap.put("source", "OPENING_BALANCE");
            snap.put("openingBalanceId", ob.get("id").toString());
            snap.put("asOfDate", asOf.toString());
            Invoice inv = invoices.saveAndFlush(new Invoice(apartmentId, flatId, period, Invoice.Type.ARREARS,
                    numbers.next(apartmentId, DocumentNumbers.Kind.INVOICE), issue, asOf, amount, write(snap), null, null, actor.userId()));
            items.save(new InvoiceItem(apartmentId, inv.getId(), "invoice.item.arrears", amount, actor.userId()));
            jdbc.update("UPDATE flat_opening_balances SET converted_invoice_id = ? WHERE apartment_id = ? AND id = ? AND converted_invoice_id IS NULL",
                    inv.getId(), apartmentId, ob.get("id"));
            created++;
            total = total.add(amount);
        }
        audit.record(apartmentId, "ARREARS_INVOICED", "INVOICE", null, Map.of("created", created, "skipped", skipped,
                "total", total.toPlainString()));
        return new ArrearsResponse(created, skipped, total);
    }

    // ------------------------------------------------------------------ adjustments

    @Transactional
    public InvoiceDetail adjust(UUID apartmentId, UUID invoiceId, AdjustmentRequest req, String idempotencyKey) {
        TenantPrincipal actor = access.require(apartmentId, Permission.INVOICE_ADJUST);
        BigDecimal amount = Money.of(req.amount(), "amount");
        if (amount.signum() == 0) {
            throw ApiException.badRequest("AMOUNT_ZERO", "Adjustment amount cannot be zero");
        }
        record Keyed(UUID invoiceId, BigDecimal amount, String reason) {
        }
        idempotency.execute(apartmentId, "invoices.adjust", idempotencyKey, new Keyed(invoiceId, amount, req.reason()),
                String.class, () -> {
                    Invoice inv = invoices.lockOne(apartmentId, invoiceId).orElseThrow(() -> ApiException.notFound("INVOICE_NOT_FOUND"));
                    inv.applyAdjustment(amount);
                    InvoiceAdjustment adj = adjustments.save(new InvoiceAdjustment(apartmentId, invoiceId, amount, req.reason().trim(),
                            actor.userId()));
                    audit.record(apartmentId, amount.signum() < 0 ? "INVOICE_CREDITED" : "INVOICE_DEBITED", "INVOICE", invoiceId,
                            Map.of("number", inv.getNumber(), "amount", amount.toPlainString(), "reason", req.reason().trim(),
                                    "adjustmentId", adj.getId().toString()));
                    invoices.saveAndFlush(inv);
                    return adj.getId().toString();
                });
        return detailUnchecked(apartmentId, invoiceId);
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PageResponse<InvoiceSummary> list(UUID apartmentId, UUID flatId, LocalDate period, Invoice.Status status,
                                             Invoice.Type type, Integer page, Integer size, String sort) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        var pageable = Paging.of(page, size, sort, SORT, Sort.by(Sort.Order.desc("dueDate"), Sort.Order.asc("number")));
        List<UUID> own = flatScope.restriction(p);
        Page<Invoice> result;
        if (own == null) {
            result = invoices.search(apartmentId, flatId, period, status, type, pageable);
        } else {
            List<UUID> scope = flatId == null ? own : own.contains(flatId) ? List.of(flatId) : List.of();
            result = scope.isEmpty() ? Page.empty(pageable) : invoices.searchInFlats(apartmentId, scope, period, status, type, pageable);
        }
        Map<UUID, String> labels = flatLabels.labels(apartmentId, result.getContent().stream().map(Invoice::getFlatId).distinct().toList());
        return PageResponse.of(result, i -> summary(i, labels));
    }

    @Transactional(readOnly = true)
    public InvoiceDetail detail(UUID apartmentId, UUID invoiceId) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        Invoice inv = invoices.findByApartmentIdAndId(apartmentId, invoiceId).orElseThrow(() -> ApiException.notFound("INVOICE_NOT_FOUND"));
        flatScope.requireVisible(p, inv.getFlatId(), "INVOICE_NOT_FOUND");
        return detailUnchecked(apartmentId, invoiceId);
    }

    private InvoiceDetail detailUnchecked(UUID apartmentId, UUID invoiceId) {
        Invoice inv = invoices.findByApartmentIdAndId(apartmentId, invoiceId).orElseThrow();
        Map<UUID, String> labels = flatLabels.labels(apartmentId, List.of(inv.getFlatId()));
        List<ItemView> itemViews = items.findByApartmentIdAndInvoiceId(apartmentId, invoiceId).stream()
                .map(i -> new ItemView(i.getDescriptionKey(), i.getAmount())).toList();
        List<AdjustmentView> adjViews = jdbc.query("""
                SELECT a.id, a.amount, a.reason, u.full_name, a.created_at FROM invoice_adjustments a
                LEFT JOIN users u ON u.id = a.approved_by WHERE a.apartment_id = ? AND a.invoice_id = ? ORDER BY a.created_at
                """, (rs, n) -> new AdjustmentView(rs.getObject("id", UUID.class), rs.getBigDecimal("amount"), rs.getString("reason"),
                rs.getString("full_name"), rs.getTimestamp("created_at").toInstant()), apartmentId, invoiceId);
        List<AllocationView> allocs = jdbc.query("""
                SELECT p.id, p.number, pa.amount, pa.status, p.paid_on FROM payment_allocations pa
                JOIN payments p ON p.apartment_id = pa.apartment_id AND p.id = pa.payment_id
                WHERE pa.apartment_id = ? AND pa.invoice_id = ? ORDER BY pa.created_at
                """, (rs, n) -> new AllocationView(rs.getObject("id", UUID.class), rs.getString("number"), rs.getBigDecimal("amount"),
                rs.getString("status"), rs.getDate("paid_on").toLocalDate()), apartmentId, invoiceId);
        return new InvoiceDetail(summary(inv, labels), inv.getRuleSnapshot(), itemViews, adjViews, allocs);
    }

    static InvoiceSummary summary(Invoice i, Map<UUID, String> labels) {
        return new InvoiceSummary(i.getId(), i.getNumber(), i.getFlatId(), labels.get(i.getFlatId()), i.getPeriod(), i.getType(),
                i.getIssueDate(), i.getDueDate(), i.getTotal(), i.getAdjustmentsTotal(), i.getPaidTotal(), i.outstanding(), i.getStatus());
    }

    private String write(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
