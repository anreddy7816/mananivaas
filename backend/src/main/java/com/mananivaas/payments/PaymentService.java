package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.audit.AuditService;
import com.mananivaas.billing.Invoice;
import com.mananivaas.billing.InvoiceRepository;
import com.mananivaas.cashbook.CashbookService;
import com.mananivaas.cashbook.FinancialAccount;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.idempotency.IdempotencyService;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.sequence.DocumentNumbers;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.receipts.Receipt;
import com.mananivaas.receipts.ReceiptRepository;
import com.mananivaas.receipts.ReceiptService;
import com.mananivaas.tenancy.ApartmentRepository;
import com.mananivaas.tenancy.FlatLabels;
import com.mananivaas.tenancy.FlatRepository;
import com.mananivaas.tenancy.FlatScope;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Manual (offline) payments: cash, UPI, bank transfer, cheque.
 *
 * <ul>
 *   <li>Recording needs a reference or evidence note; a screenshot alone is not proof (spec §2).</li>
 *   <li>Nothing counts until an authorized person confirms; then allocations apply, invoice totals
 *       change under row locks and a cashbook receipt is appended, all in one transaction.</li>
 *   <li>Corrections are reversals, never deletions.</li>
 * </ul>
 */
@Service
public class PaymentService {
    private static final Map<String, String> SORT = Map.of("paidOn", "paidOn", "createdAt", "createdAt", "number", "number");

    public record AllocationInput(@NotNull UUID invoiceId, @NotNull BigDecimal amount) {
    }

    public record PreviewRequest(@NotNull UUID flatId, @NotNull BigDecimal amount) {
    }

    public record ManualPaymentRequest(@NotNull UUID flatId, @NotNull BigDecimal amount, @NotNull Payment.Method method,
                                       @Size(max = 100) String reference, @NotNull LocalDate paidOn, @NotNull UUID accountId,
                                       @Size(max = 500) String evidenceNote,
                                       @Valid @Size(max = 50) List<AllocationInput> allocations,
                                       boolean confirmNow) {
    }

    public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record AllocationPreview(UUID flatId, BigDecimal amount, List<AllocationPlanner.Line> allocations,
                                    BigDecimal allocated, BigDecimal advance) {
    }

    public record AllocationView(UUID invoiceId, String invoiceNumber, BigDecimal amount, PaymentAllocation.Status status) {
    }

    public record ReceiptRef(UUID id, String receiptNo, Receipt.Status status) {
    }

    public record PaymentView(UUID id, String number, UUID flatId, String flatLabel, BigDecimal amount, String currency,
                              Payment.Method method, Payment.Status status, String reference, LocalDate paidOn,
                              UUID accountId, String evidenceNote, BigDecimal unallocatedAmount, BigDecimal refundedAmount,
                              Instant confirmedAt, String rejectionReason, UUID orderId, String provider,
                              List<AllocationView> allocations, ReceiptRef receipt) {
    }

    public record CreditApplication(UUID flatId, BigDecimal applied, List<AllocationView> allocations) {
    }

    private final PaymentRepository payments;
    private final PaymentAllocationRepository allocations;
    private final InvoiceRepository invoices;
    private final CashbookService cashbook;
    private final FlatRepository flats;
    private final FlatLabels flatLabels;
    private final FlatScope flatScope;
    private final ApartmentRepository apartments;
    private final DocumentNumbers numbers;
    private final IdempotencyService idempotency;
    private final TenantAccess access;
    private final AuditService audit;
    private final ReceiptService receiptService;
    private final ReceiptRepository receipts;
    private final PaymentReversalRepository reversals;
    private final com.mananivaas.common.PeriodLocks periodLocks;
    private final Clock clock;

    public PaymentService(PaymentRepository payments, PaymentAllocationRepository allocations, InvoiceRepository invoices,
                          CashbookService cashbook, FlatRepository flats, FlatLabels flatLabels, FlatScope flatScope,
                          ApartmentRepository apartments, DocumentNumbers numbers, IdempotencyService idempotency,
                          TenantAccess access, AuditService audit, ReceiptService receiptService, ReceiptRepository receipts,
                          PaymentReversalRepository reversals, com.mananivaas.common.PeriodLocks periodLocks, Clock clock) {
        this.periodLocks = periodLocks;
        this.receiptService = receiptService;
        this.receipts = receipts;
        this.reversals = reversals;
        this.payments = payments;
        this.allocations = allocations;
        this.invoices = invoices;
        this.cashbook = cashbook;
        this.flats = flats;
        this.flatLabels = flatLabels;
        this.flatScope = flatScope;
        this.apartments = apartments;
        this.numbers = numbers;
        this.idempotency = idempotency;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    // ------------------------------------------------------------------ preview / record

    @Transactional(readOnly = true)
    public AllocationPreview preview(UUID apartmentId, PreviewRequest req) {
        access.require(apartmentId, Permission.PAYMENT_RECORD);
        BigDecimal amount = Money.positive(req.amount(), "amount");
        requireFlat(apartmentId, req.flatId());
        AllocationPlanner.Plan plan = AllocationPlanner.oldestFirst(amount, openInvoices(apartmentId, req.flatId()));
        return new AllocationPreview(req.flatId(), amount, plan.lines(), plan.allocated(), plan.advance());
    }

    @Transactional
    public PaymentView recordManual(UUID apartmentId, ManualPaymentRequest req, String idempotencyKey) {
        TenantPrincipal actor = access.require(apartmentId, Permission.PAYMENT_RECORD);
        BigDecimal amount = Money.positive(req.amount(), "amount");
        String reference = trimToNull(req.reference());
        String evidence = trimToNull(req.evidenceNote());
        String normalized = reference == null ? null : normalizeReference(reference);
        if (req.method() != Payment.Method.CASH && reference == null) {
            throw ApiException.badRequest("REFERENCE_REQUIRED", "A UPI reference, UTR or cheque number is required");
        }
        if (reference == null && evidence == null) {
            throw ApiException.badRequest("EVIDENCE_REQUIRED", "Give a receipt-book reference or an evidence note for cash");
        }
        if (req.paidOn().isAfter(today())) {
            throw ApiException.unprocessable("DATE_IN_FUTURE", "Payment date cannot be in the future");
        }
        if (req.confirmNow() && !actor.can(Permission.PAYMENT_CONFIRM)) {
            throw ApiException.forbidden();
        }
        periodLocks.requireOpen(apartmentId, req.paidOn());
        return idempotency.execute(apartmentId, "payments.manual", idempotencyKey, req, PaymentView.class, () -> {
            requireFlat(apartmentId, req.flatId());
            FinancialAccount account = cashbook.requireAccount(apartmentId, req.accountId());
            boolean cash = req.method() == Payment.Method.CASH;
            if (cash != (account.getType() == FinancialAccount.Type.CASH)) {
                throw ApiException.unprocessable("ACCOUNT_METHOD_MISMATCH",
                        cash ? "Cash must be deposited to a cash account" : "Non-cash payments must go to a bank account");
            }
            if (normalized != null && payments.referenceInUse(apartmentId, req.method(), normalized)) {
                throw ApiException.conflict("DUPLICATE_REFERENCE", "A payment with this reference was already recorded");
            }
            List<AllocationPlanner.OpenInvoice> open = openInvoices(apartmentId, req.flatId());
            AllocationPlanner.Plan plan;
            if (req.allocations() == null || req.allocations().isEmpty()) {
                plan = AllocationPlanner.oldestFirst(amount, open);
            } else {
                Map<UUID, BigDecimal> requested = new LinkedHashMap<>();
                for (AllocationInput a : req.allocations()) {
                    if (requested.put(a.invoiceId(), a.amount()) != null) {
                        throw ApiException.unprocessable("ALLOCATION_INVOICE_INVALID", "Each invoice may appear only once");
                    }
                }
                plan = AllocationPlanner.explicit(amount, requested, open);
            }
            Payment p = payments.save(new Payment(apartmentId, req.flatId(), numbers.next(apartmentId, DocumentNumbers.Kind.PAYMENT),
                    amount, req.method(), reference, normalized, req.paidOn(), account.getId(), evidence, plan.advance(), actor.userId()));
            for (AllocationPlanner.Line line : plan.lines()) {
                allocations.save(new PaymentAllocation(apartmentId, p.getId(), line.invoiceId(), line.amount(),
                        PaymentAllocation.Status.PLANNED, actor.userId()));
            }
            audit.record(apartmentId, "PAYMENT_RECORDED", "PAYMENT", p.getId(), Map.of(
                    "number", p.getNumber(), "amount", amount.toPlainString(), "method", req.method().name(),
                    "allocated", plan.allocated().toPlainString(), "advance", plan.advance().toPlainString()));
            if (req.confirmNow()) {
                doConfirm(apartmentId, p, actor);
            }
            return toView(apartmentId, p);
        });
    }

    // ------------------------------------------------------------------ confirm / reject / reverse

    @Transactional
    public PaymentView confirm(UUID apartmentId, UUID paymentId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.PAYMENT_CONFIRM);
        Payment p = payments.lockOne(apartmentId, paymentId).orElseThrow(() -> ApiException.notFound("PAYMENT_NOT_FOUND"));
        if (p.getStatus() == Payment.Status.CONFIRMED) {
            return toView(apartmentId, p); // idempotent
        }
        doConfirm(apartmentId, p, actor);
        return toView(apartmentId, p);
    }

    private void doConfirm(UUID apartmentId, Payment p, TenantPrincipal actor) {
        if (p.getStatus() != Payment.Status.PENDING_CONFIRMATION) {
            throw ApiException.unprocessable("INVALID_PAYMENT_STATE", "Only pending payments can be confirmed");
        }
        periodLocks.requireOpen(apartmentId, p.getPaidOn());
        boolean makerChecker = apartments.findById(apartmentId).map(a -> a.isPaymentMakerChecker()).orElse(false);
        if (makerChecker && p.getRecordedBy().equals(actor.userId())) {
            throw ApiException.unprocessable("SELF_CONFIRMATION_NOT_ALLOWED",
                    "Another treasurer or administrator must confirm payments you recorded");
        }
        List<PaymentAllocation> planned = allocations.findByApartmentIdAndPaymentId(apartmentId, p.getId()).stream()
                .filter(a -> a.getStatus() == PaymentAllocation.Status.PLANNED).toList();
        Map<UUID, Invoice> locked = lockInvoices(apartmentId, planned.stream().map(PaymentAllocation::getInvoiceId).toList());
        for (PaymentAllocation a : planned) {
            locked.get(a.getInvoiceId()).applyPayment(a.getAmount()); // 409 if no longer outstanding
            a.setStatus(PaymentAllocation.Status.APPLIED);
        }
        p.confirm(actor.userId(), clock.instant());
        cashbook.recordReceipt(apartmentId, p.getAccountId(), p.getId(), p.getAmount(), p.getPaidOn(),
                "Payment " + p.getNumber(), actor.userId());
        receiptService.issue(apartmentId, p, actor.userId());
        audit.record(apartmentId, "PAYMENT_CONFIRMED", "PAYMENT", p.getId(), Map.of("number", p.getNumber(),
                "amount", p.getAmount().toPlainString(), "recordedBy", p.getRecordedBy().toString()));
        payments.saveAndFlush(p);
    }

    @Transactional
    public PaymentView reject(UUID apartmentId, UUID paymentId, ReasonRequest req) {
        access.require(apartmentId, Permission.PAYMENT_CONFIRM);
        Payment p = payments.lockOne(apartmentId, paymentId).orElseThrow(() -> ApiException.notFound("PAYMENT_NOT_FOUND"));
        if (p.getStatus() != Payment.Status.PENDING_CONFIRMATION) {
            throw ApiException.unprocessable("INVALID_PAYMENT_STATE", "Only pending payments can be rejected");
        }
        allocations.findByApartmentIdAndPaymentId(apartmentId, paymentId).forEach(a -> a.setStatus(PaymentAllocation.Status.VOIDED));
        p.reject(req.reason().trim());
        audit.record(apartmentId, "PAYMENT_REJECTED", "PAYMENT", p.getId(), Map.of("number", p.getNumber(), "reason", req.reason().trim()));
        payments.saveAndFlush(p);
        return toView(apartmentId, p);
    }

    /** Full reversal of a confirmed payment (e.g. bounced cheque, wrong flat). */
    @Transactional
    public PaymentView reverse(UUID apartmentId, UUID paymentId, ReasonRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.PAYMENT_REVERSE);
        Payment p = payments.lockOne(apartmentId, paymentId).orElseThrow(() -> ApiException.notFound("PAYMENT_NOT_FOUND"));
        if (p.getMethod() == Payment.Method.ONLINE) {
            throw ApiException.unprocessable("ONLINE_PAYMENT_USE_REFUND", "Online payments are returned through a provider refund");
        }
        if (p.getStatus() != Payment.Status.CONFIRMED) {
            throw ApiException.unprocessable("INVALID_PAYMENT_STATE", "Only confirmed payments can be reversed");
        }
        List<PaymentAllocation> applied = allocations.findByApartmentIdAndPaymentId(apartmentId, paymentId).stream()
                .filter(a -> a.getStatus() == PaymentAllocation.Status.APPLIED).toList();
        Map<UUID, Invoice> locked = lockInvoices(apartmentId, applied.stream().map(PaymentAllocation::getInvoiceId).toList());
        for (PaymentAllocation a : applied) {
            locked.get(a.getInvoiceId()).reversePayment(a.getAmount());
            a.setStatus(PaymentAllocation.Status.REVERSED);
        }
        cashbook.reverseReceipt(apartmentId, p.getId(), today(), "Reversal of " + p.getNumber(), actor.userId());
        p.markReversed(req.reason().trim());
        PaymentReversal reversal = new PaymentReversal(apartmentId, p.getId(), PaymentReversal.Type.MANUAL_REVERSAL, p.getAmount(),
                PaymentReversal.Status.PROCESSED, null, req.reason().trim(), actor.userId());
        reversal.markProcessed(clock.instant());
        reversals.save(reversal);
        receiptService.syncStatus(apartmentId, p);
        audit.record(apartmentId, "PAYMENT_REVERSED", "PAYMENT", p.getId(), Map.of("number", p.getNumber(),
                "amount", p.getAmount().toPlainString(), "reason", req.reason().trim()));
        payments.saveAndFlush(p);
        return toView(apartmentId, p);
    }

    /** Applies a flat's advance credit (confirmed, unallocated money) to its open invoices, oldest first. */
    @Transactional
    public CreditApplication applyCredit(UUID apartmentId, UUID flatId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.PAYMENT_CONFIRM);
        requireFlat(apartmentId, flatId);
        List<Payment> credits = payments.lockCredit(apartmentId, flatId);
        List<Invoice> open = invoices.openForFlat(apartmentId, flatId);
        Map<UUID, Invoice> locked = lockInvoices(apartmentId, open.stream().map(Invoice::getId).toList());
        List<Invoice> ordered = open.stream().map(i -> locked.get(i.getId())).toList();
        List<AllocationView> made = new ArrayList<>();
        BigDecimal applied = Money.ZERO;
        int idx = 0;
        for (Payment credit : credits) {
            while (credit.getUnallocatedAmount().signum() > 0 && idx < ordered.size()) {
                Invoice inv = ordered.get(idx);
                BigDecimal available = inv.outstanding().subtract(allocations.plannedFor(apartmentId, inv.getId()));
                if (available.signum() <= 0) {
                    idx++;
                    continue;
                }
                BigDecimal take = Money.min(available, credit.getUnallocatedAmount());
                inv.applyPayment(take);
                credit.consumeCredit(take);
                allocations.save(new PaymentAllocation(apartmentId, credit.getId(), inv.getId(), take,
                        PaymentAllocation.Status.APPLIED, actor.userId()));
                made.add(new AllocationView(inv.getId(), inv.getNumber(), take, PaymentAllocation.Status.APPLIED));
                applied = applied.add(take);
            }
        }
        if (applied.signum() > 0) {
            audit.record(apartmentId, "CREDIT_APPLIED", "FLAT", flatId, Map.of("amount", applied.toPlainString(), "allocations", made.size()));
        }
        return new CreditApplication(flatId, applied, made);
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PageResponse<PaymentView> list(UUID apartmentId, UUID flatId, Payment.Status status, Integer page, Integer size, String sort) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        var pageable = Paging.of(page, size, sort, SORT, Sort.by(Sort.Order.desc("paidOn"), Sort.Order.desc("number")));
        List<UUID> own = flatScope.restriction(p);
        Page<Payment> result;
        if (own == null) {
            result = payments.search(apartmentId, flatId, status, pageable);
        } else {
            List<UUID> scope = flatId == null ? own : own.contains(flatId) ? List.of(flatId) : List.of();
            result = scope.isEmpty() ? Page.empty(pageable) : payments.searchInFlats(apartmentId, scope, status, pageable);
        }
        Map<UUID, List<PaymentAllocation>> allocs = allocations.findByApartmentIdAndPaymentIdIn(apartmentId,
                        result.getContent().stream().map(Payment::getId).toList())
                .stream().collect(Collectors.groupingBy(PaymentAllocation::getPaymentId));
        Map<UUID, String> labels = flatLabels.labels(apartmentId, result.getContent().stream().map(Payment::getFlatId).distinct().toList());
        Map<UUID, String> invoiceNumbers = invoiceNumbers(apartmentId, allocs.values().stream().flatMap(List::stream).toList());
        Map<UUID, Receipt> receiptByPayment = receipts.findByApartmentIdAndPaymentIdIn(apartmentId,
                result.getContent().stream().map(Payment::getId).toList()).stream()
                .collect(Collectors.toMap(Receipt::getPaymentId, Function.identity()));
        return PageResponse.of(result, x -> toView(x, labels, allocs.getOrDefault(x.getId(), List.of()), invoiceNumbers,
                receiptByPayment.get(x.getId())));
    }

    @Transactional(readOnly = true)
    public PaymentView get(UUID apartmentId, UUID paymentId) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        Payment payment = payments.findByApartmentIdAndId(apartmentId, paymentId).orElseThrow(() -> ApiException.notFound("PAYMENT_NOT_FOUND"));
        flatScope.requireVisible(p, payment.getFlatId(), "PAYMENT_NOT_FOUND");
        return toView(apartmentId, payment);
    }

    // ------------------------------------------------------------------ helpers

    static String normalizeReference(String reference) {
        return reference.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private void requireFlat(UUID apartmentId, UUID flatId) {
        flats.findByApartmentIdAndId(apartmentId, flatId).orElseThrow(() -> ApiException.notFound("FLAT_NOT_FOUND"));
    }

    /** Open invoices with amounts already planned by other pending payments subtracted. */
    private List<AllocationPlanner.OpenInvoice> openInvoices(UUID apartmentId, UUID flatId) {
        return invoices.openForFlat(apartmentId, flatId).stream()
                .map(i -> new AllocationPlanner.OpenInvoice(i.getId(), i.getNumber(), i.getDueDate(), i.getPeriod(),
                        i.outstanding().subtract(allocations.plannedFor(apartmentId, i.getId()))))
                .toList();
    }

    private Map<UUID, Invoice> lockInvoices(UUID apartmentId, List<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return invoices.lockAll(apartmentId, ids.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(Invoice::getId, Function.identity()));
    }

    private Map<UUID, String> invoiceNumbers(UUID apartmentId, List<PaymentAllocation> allocs) {
        Map<UUID, String> out = new java.util.HashMap<>();
        for (UUID id : allocs.stream().map(PaymentAllocation::getInvoiceId).distinct().toList()) {
            invoices.findByApartmentIdAndId(apartmentId, id).ifPresent(i -> out.put(id, i.getNumber()));
        }
        return out;
    }

    public PaymentView toView(UUID apartmentId, Payment p) {
        List<PaymentAllocation> allocs = allocations.findByApartmentIdAndPaymentId(apartmentId, p.getId());
        return toView(p, flatLabels.labels(apartmentId, List.of(p.getFlatId())), allocs, invoiceNumbers(apartmentId, allocs),
                receipts.findByApartmentIdAndPaymentId(apartmentId, p.getId()).orElse(null));
    }

    private static PaymentView toView(Payment p, Map<UUID, String> labels, List<PaymentAllocation> allocs, Map<UUID, String> numbers,
                                      Receipt receipt) {
        return new PaymentView(p.getId(), p.getNumber(), p.getFlatId(), labels.get(p.getFlatId()), p.getAmount(), p.getCurrency(),
                p.getMethod(), p.getStatus(), p.getReference(), p.getPaidOn(), p.getAccountId(), p.getEvidenceNote(),
                p.getUnallocatedAmount(), p.getRefundedAmount(), p.getConfirmedAt(), p.getRejectionReason(), p.getOrderId(),
                p.getProvider(),
                allocs.stream().map(a -> new AllocationView(a.getInvoiceId(), numbers.get(a.getInvoiceId()), a.getAmount(), a.getStatus()))
                        .toList(),
                receipt == null ? null : new ReceiptRef(receipt.getId(), receipt.getReceiptNo(), receipt.getStatus()));
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
