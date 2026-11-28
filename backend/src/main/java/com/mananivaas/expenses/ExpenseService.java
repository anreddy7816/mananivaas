package com.mananivaas.expenses;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.attachments.Attachment;
import com.mananivaas.attachments.AttachmentService;
import com.mananivaas.audit.AuditService;
import com.mananivaas.cashbook.CashbookService;
import com.mananivaas.cashbook.FinancialAccount;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.PeriodLocks;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.idempotency.IdempotencyService;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.sequence.DocumentNumbers;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.tenancy.ApartmentRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Expense workflow (spec §2): drafts are edited by treasurers/admins, submitted, approved or rejected
 * by an administrator — never by the person who created or submitted it when maker-checker is on —
 * and paid in one or more payments (a separate event, Idempotency-Key required). Corrections are
 * payment reversals and voids, each audited. Water-tanker expenses carry litres, supplier and
 * delivery date; the unit price is derived.
 */
@Service
public class ExpenseService {
    private static final Map<String, String> SORT = Map.of("incurredDate", "incurredDate", "createdAt", "createdAt",
            "number", "number", "amount", "amount");

    public record TankerInput(@NotNull @Min(1) @Max(100000) Integer litres, LocalDate deliveryDate, @Size(max = 30) String vehicleRef) {
    }

    public record ExpenseRequest(@NotNull UUID categoryId, UUID vendorId, @Size(max = 150) String payeeName,
                                 @NotNull LocalDate incurredDate, @NotNull BigDecimal amount,
                                 @NotBlank @Size(max = 300) String description, @Size(max = 1000) String notes,
                                 @Valid TankerInput tanker, Long version) {
    }

    public record ReasonRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record PayRequest(@NotNull UUID accountId, BigDecimal amount, @NotNull LocalDate paidOn,
                             @NotNull ExpensePayment.Method method, @Size(max = 100) String reference) {
    }

    public record TankerView(int litres, LocalDate deliveryDate, String vehicleRef, BigDecimal pricePerLitre) {
    }

    public record PaymentView(UUID id, UUID accountId, BigDecimal amount, LocalDate paidOn, ExpensePayment.Method method,
                              String reference, ExpensePayment.Status status, String reversalReason) {
    }

    public record ExpenseView(UUID id, String number, UUID categoryId, String categoryCode, String categoryLabelEn,
                              String categoryLabelTe, boolean water, UUID vendorId, String vendorName, String payeeName,
                              LocalDate incurredDate, BigDecimal amount, BigDecimal paidTotal, BigDecimal outstanding,
                              String description, String notes, Expense.Status status, UUID createdBy, UUID submittedBy,
                              Instant submittedAt, UUID approvedBy, Instant approvedAt, String decisionReason, TankerView tanker,
                              List<PaymentView> payments, List<AttachmentService.AttachmentView> attachments, Long version) {
    }

    private final ExpenseRepository expenses;
    private final ExpensePaymentRepository payments;
    private final ExpenseCategoryRepository categories;
    private final VendorRepository vendors;
    private final TankerDeliveryRepository tankers;
    private final AttachmentService attachments;
    private final CashbookService cashbook;
    private final ApartmentRepository apartments;
    private final DocumentNumbers numbers;
    private final IdempotencyService idempotency;
    private final PeriodLocks periodLocks;
    private final TenantAccess access;
    private final AuditService audit;
    private final Clock clock;

    public ExpenseService(ExpenseRepository expenses, ExpensePaymentRepository payments, ExpenseCategoryRepository categories,
                          VendorRepository vendors, TankerDeliveryRepository tankers, AttachmentService attachments,
                          CashbookService cashbook, ApartmentRepository apartments, DocumentNumbers numbers,
                          IdempotencyService idempotency, PeriodLocks periodLocks, TenantAccess access, AuditService audit, Clock clock) {
        this.expenses = expenses;
        this.payments = payments;
        this.categories = categories;
        this.vendors = vendors;
        this.tankers = tankers;
        this.attachments = attachments;
        this.cashbook = cashbook;
        this.apartments = apartments;
        this.numbers = numbers;
        this.idempotency = idempotency;
        this.periodLocks = periodLocks;
        this.access = access;
        this.audit = audit;
        this.clock = clock;
    }

    private LocalDate today() {
        return LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
    }

    // ------------------------------------------------------------------ drafts

    @Transactional
    public ExpenseView create(UUID apartmentId, ExpenseRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_WRITE);
        Validated v = validate(apartmentId, req);
        Expense e = expenses.save(new Expense(apartmentId, numbers.next(apartmentId, DocumentNumbers.Kind.EXPENSE), v.category.getId(),
                req.vendorId(), trimToNull(req.payeeName()), req.incurredDate(), v.amount, req.description().trim(),
                trimToNull(req.notes()), actor.userId()));
        expenses.saveAndFlush(e);
        if (v.category.isWater()) {
            tankers.save(new TankerDelivery(apartmentId, e.getId(), req.vendorId(), req.tanker().litres(),
                    req.tanker().deliveryDate() == null ? req.incurredDate() : req.tanker().deliveryDate(),
                    trimToNull(req.tanker().vehicleRef()), actor.userId()));
        }
        audit.record(apartmentId, "EXPENSE_CREATED", "EXPENSE", e.getId(), Map.of("number", e.getNumber(),
                "amount", v.amount.toPlainString(), "category", v.category.getCode()));
        return view(apartmentId, e);
    }

    @Transactional
    public ExpenseView update(UUID apartmentId, UUID expenseId, ExpenseRequest req) {
        access.require(apartmentId, Permission.EXPENSE_WRITE);
        Expense e = expenses.lockOne(apartmentId, expenseId).orElseThrow(() -> ApiException.notFound("EXPENSE_NOT_FOUND"));
        if (req.version() == null || !Objects.equals(req.version(), e.getVersion())) {
            throw ApiException.conflict("STALE_VERSION", "The record was changed by someone else; reload and retry");
        }
        if (e.getStatus() != Expense.Status.DRAFT) {
            throw ApiException.unprocessable("EXPENSE_NOT_EDITABLE", "Only drafts can be edited");
        }
        Validated v = validate(apartmentId, req);
        e.edit(v.category.getId(), req.vendorId(), trimToNull(req.payeeName()), req.incurredDate(), v.amount,
                req.description().trim(), trimToNull(req.notes()));
        TankerDelivery t = tankers.findByApartmentIdAndExpenseId(apartmentId, e.getId()).orElse(null);
        if (v.category.isWater()) {
            LocalDate delivered = req.tanker().deliveryDate() == null ? req.incurredDate() : req.tanker().deliveryDate();
            if (t == null) {
                tankers.save(new TankerDelivery(apartmentId, e.getId(), req.vendorId(), req.tanker().litres(), delivered,
                        trimToNull(req.tanker().vehicleRef()), e.getCreatedBy()));
            } else {
                t.edit(req.vendorId(), req.tanker().litres(), delivered, trimToNull(req.tanker().vehicleRef()));
            }
        } else if (t != null) {
            throw ApiException.unprocessable("CATEGORY_CHANGE_NOT_ALLOWED", "A tanker expense cannot be moved to another category");
        }
        audit.record(apartmentId, "EXPENSE_UPDATED", "EXPENSE", e.getId(), Map.of("number", e.getNumber(), "amount", v.amount.toPlainString()));
        return view(apartmentId, expenses.saveAndFlush(e));
    }

    private record Validated(ExpenseCategory category, BigDecimal amount) {
    }

    private Validated validate(UUID apartmentId, ExpenseRequest req) {
        BigDecimal amount = Money.positive(req.amount(), "amount");
        ExpenseCategory category = categories.findByApartmentIdAndId(apartmentId, req.categoryId())
                .filter(ExpenseCategory::isActive).orElseThrow(() -> ApiException.notFound("CATEGORY_NOT_FOUND"));
        if (req.vendorId() != null) {
            vendors.findByApartmentIdAndId(apartmentId, req.vendorId()).orElseThrow(() -> ApiException.notFound("VENDOR_NOT_FOUND"));
        } else if (trimToNull(req.payeeName()) == null) {
            throw ApiException.badRequest("PAYEE_REQUIRED", "Choose a vendor or enter the payee name");
        }
        if (req.incurredDate().isAfter(today())) {
            throw ApiException.unprocessable("DATE_IN_FUTURE", "The expense date cannot be in the future");
        }
        if (category.isWater()) {
            if (req.tanker() == null) {
                throw ApiException.badRequest("TANKER_DETAILS_REQUIRED", "Water tanker expenses need litres and delivery details");
            }
            if (req.vendorId() == null) {
                throw ApiException.badRequest("TANKER_SUPPLIER_REQUIRED", "Choose the tanker supplier");
            }
            if (req.tanker().deliveryDate() != null && req.tanker().deliveryDate().isAfter(today())) {
                throw ApiException.unprocessable("DATE_IN_FUTURE", "The delivery date cannot be in the future");
            }
        } else if (req.tanker() != null) {
            throw ApiException.badRequest("TANKER_NOT_ALLOWED", "Tanker details belong to a water tanker category");
        }
        return new Validated(category, amount);
    }

    // ------------------------------------------------------------------ workflow

    @Transactional
    public ExpenseView submit(UUID apartmentId, UUID expenseId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_WRITE);
        Expense e = lock(apartmentId, expenseId);
        e.submit(actor.userId(), clock.instant());
        audit.record(apartmentId, "EXPENSE_SUBMITTED", "EXPENSE", e.getId(), Map.of("number", e.getNumber(), "amount", e.getAmount().toPlainString()));
        return view(apartmentId, expenses.saveAndFlush(e));
    }

    @Transactional
    public ExpenseView approve(UUID apartmentId, UUID expenseId) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_APPROVE);
        Expense e = lock(apartmentId, expenseId);
        requireNotMaker(apartmentId, e, actor);
        e.approve(actor.userId(), clock.instant());
        audit.record(apartmentId, "EXPENSE_APPROVED", "EXPENSE", e.getId(), Map.of("number", e.getNumber(),
                "amount", e.getAmount().toPlainString(), "createdBy", e.getCreatedBy().toString()));
        return view(apartmentId, expenses.saveAndFlush(e));
    }

    @Transactional
    public ExpenseView reject(UUID apartmentId, UUID expenseId, ReasonRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_APPROVE);
        Expense e = lock(apartmentId, expenseId);
        requireNotMaker(apartmentId, e, actor);
        e.reject(actor.userId(), clock.instant(), req.reason().trim());
        audit.record(apartmentId, "EXPENSE_REJECTED", "EXPENSE", e.getId(), Map.of("number", e.getNumber(), "reason", req.reason().trim()));
        return view(apartmentId, expenses.saveAndFlush(e));
    }

    private void requireNotMaker(UUID apartmentId, Expense e, TenantPrincipal actor) {
        boolean makerChecker = apartments.findById(apartmentId).map(a -> a.isExpenseMakerChecker()).orElse(true);
        if (makerChecker && (actor.userId().equals(e.getCreatedBy()) || actor.userId().equals(e.getSubmittedBy()))) {
            throw ApiException.unprocessable("SELF_APPROVAL_NOT_ALLOWED", "Another administrator must decide on an expense you created or submitted");
        }
    }

    @Transactional
    public ExpenseView pay(UUID apartmentId, UUID expenseId, PayRequest req, String idempotencyKey) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_PAY);
        return idempotency.execute(apartmentId, "expenses.pay", idempotencyKey, Map.of("expense", expenseId, "request", req), ExpenseView.class, () -> {
            Expense e = lock(apartmentId, expenseId);
            BigDecimal amount = req.amount() == null ? e.outstanding() : Money.positive(req.amount(), "amount");
            if (req.paidOn().isAfter(today())) {
                throw ApiException.unprocessable("DATE_IN_FUTURE", "The payment date cannot be in the future");
            }
            periodLocks.requireOpen(apartmentId, req.paidOn());
            String reference = trimToNull(req.reference());
            if (req.method() != ExpensePayment.Method.CASH && reference == null) {
                throw ApiException.badRequest("REFERENCE_REQUIRED", "A UPI reference, UTR or cheque number is required");
            }
            FinancialAccount account = cashbook.requireAccount(apartmentId, req.accountId());
            boolean cash = req.method() == ExpensePayment.Method.CASH;
            if (account.getType() == FinancialAccount.Type.CLEARING || cash != (account.getType() == FinancialAccount.Type.CASH)) {
                throw ApiException.unprocessable("ACCOUNT_METHOD_MISMATCH",
                        cash ? "Cash must be paid from a cash account" : "Non-cash payments must be made from a bank account");
            }
            e.applyPayment(amount);
            ExpensePayment p = payments.save(new ExpensePayment(apartmentId, e.getId(), account.getId(), amount, req.paidOn(), req.method(),
                    reference, actor.userId()));
            payments.saveAndFlush(p);
            cashbook.recordExpensePayment(apartmentId, account.getId(), p.getId(), amount, req.paidOn(),
                    "Expense " + e.getNumber(), actor.userId());
            audit.record(apartmentId, "EXPENSE_PAID", "EXPENSE", e.getId(), Map.of("number", e.getNumber(), "amount", amount.toPlainString(),
                    "account", account.getName(), "method", req.method().name()));
            return view(apartmentId, expenses.saveAndFlush(e));
        });
    }

    @Transactional
    public ExpenseView reversePayment(UUID apartmentId, UUID expenseId, UUID paymentId, ReasonRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.EXPENSE_CORRECT);
        Expense e = lock(apartmentId, expenseId);
        ExpensePayment p = payments.lockOne(apartmentId, paymentId).filter(x -> x.getExpenseId().equals(e.getId()))
                .orElseThrow(() -> ApiException.notFound("EXPENSE_PAYMENT_NOT_FOUND"));
        if (p.getStatus() != ExpensePayment.Status.PAID) {
            throw ApiException.unprocessable("INVALID_EXPENSE_STATE", "This payment is already reversed");
        }
        p.reverse(actor.userId(), clock.instant(), req.reason().trim());
        e.reversePayment(p.getAmount());
        cashbook.reverseExpensePayment(apartmentId, p.getId(), today(), "Reversal of expense " + e.getNumber(), actor.userId());
        payments.saveAndFlush(p);
        audit.record(apartmentId, "EXPENSE_PAYMENT_REVERSED", "EXPENSE", e.getId(), Map.of("number", e.getNumber(),
                "amount", p.getAmount().toPlainString(), "reason", req.reason().trim()));
        return view(apartmentId, expenses.saveAndFlush(e));
    }

    @Transactional
    public ExpenseView voidExpense(UUID apartmentId, UUID expenseId, ReasonRequest req) {
        access.require(apartmentId, Permission.EXPENSE_CORRECT);
        Expense e = lock(apartmentId, expenseId);
        e.voidExpense(req.reason().trim());
        audit.record(apartmentId, "EXPENSE_VOIDED", "EXPENSE", e.getId(), Map.of("number", e.getNumber(), "reason", req.reason().trim()));
        return view(apartmentId, expenses.saveAndFlush(e));
    }

    // ------------------------------------------------------------------ queries

    @Transactional(readOnly = true)
    public PageResponse<ExpenseView> list(UUID apartmentId, Expense.Status status, UUID categoryId, LocalDate from, LocalDate to,
                                          Integer page, Integer size, String sort) {
        access.require(apartmentId, Permission.EXPENSE_READ);
        var pageable = Paging.of(page, size, sort, SORT, Sort.by(Sort.Order.desc("incurredDate"), Sort.Order.desc("number")));
        Page<Expense> result = expenses.search(apartmentId, status, categoryId, from == null ? LocalDate.of(2000, 1, 1) : from,
                to == null ? LocalDate.of(2999, 12, 31) : to, pageable);
        List<UUID> ids = result.getContent().stream().map(Expense::getId).toList();
        Lookup lookup = lookup(apartmentId, result.getContent());
        Map<UUID, List<ExpensePayment>> pays = payments.findByApartmentIdAndExpenseIdIn(apartmentId, ids).stream()
                .collect(Collectors.groupingBy(ExpensePayment::getExpenseId));
        Map<UUID, TankerDelivery> tk = tankers.findByApartmentIdAndExpenseIdIn(apartmentId, ids).stream()
                .collect(Collectors.toMap(TankerDelivery::getExpenseId, Function.identity()));
        Map<UUID, List<AttachmentService.AttachmentView>> att = attachments.forOwners(apartmentId, Attachment.OwnerType.EXPENSE, ids, false);
        return PageResponse.of(result, e -> view(e, lookup, pays.getOrDefault(e.getId(), List.of()), tk.get(e.getId()),
                att.getOrDefault(e.getId(), List.of())));
    }

    @Transactional(readOnly = true)
    public ExpenseView get(UUID apartmentId, UUID expenseId) {
        access.require(apartmentId, Permission.EXPENSE_READ);
        return view(apartmentId, expenses.findByApartmentIdAndId(apartmentId, expenseId).orElseThrow(() -> ApiException.notFound("EXPENSE_NOT_FOUND")));
    }

    // ------------------------------------------------------------------ helpers

    private Expense lock(UUID apartmentId, UUID expenseId) {
        return expenses.lockOne(apartmentId, expenseId).orElseThrow(() -> ApiException.notFound("EXPENSE_NOT_FOUND"));
    }

    private record Lookup(Map<UUID, ExpenseCategory> categories, Map<UUID, Vendor> vendors) {
    }

    private Lookup lookup(UUID apartmentId, List<Expense> list) {
        Map<UUID, ExpenseCategory> cats = categories.findByApartmentIdOrderByCode(apartmentId).stream()
                .collect(Collectors.toMap(ExpenseCategory::getId, Function.identity()));
        List<UUID> vendorIds = list.stream().map(Expense::getVendorId).filter(Objects::nonNull).distinct().toList();
        Map<UUID, Vendor> vs = vendorIds.isEmpty() ? Map.of() : vendors.findByApartmentIdAndIdIn(apartmentId, vendorIds).stream()
                .collect(Collectors.toMap(Vendor::getId, Function.identity()));
        return new Lookup(cats, vs);
    }

    ExpenseView view(UUID apartmentId, Expense e) {
        return view(e, lookup(apartmentId, List.of(e)), payments.findByApartmentIdAndExpenseIdOrderByCreatedAt(apartmentId, e.getId()),
                tankers.findByApartmentIdAndExpenseId(apartmentId, e.getId()).orElse(null),
                attachments.forOwner(apartmentId, Attachment.OwnerType.EXPENSE, e.getId(), false));
    }

    private static ExpenseView view(Expense e, Lookup lookup, List<ExpensePayment> pays, TankerDelivery t,
                                    List<AttachmentService.AttachmentView> att) {
        ExpenseCategory c = lookup.categories().get(e.getCategoryId());
        Vendor v = e.getVendorId() == null ? null : lookup.vendors().get(e.getVendorId());
        TankerView tv = t == null ? null : new TankerView(t.getLitres(), t.getDeliveryDate(), t.getVehicleRef(), perLitre(e.getAmount(), t.getLitres()));
        return new ExpenseView(e.getId(), e.getNumber(), e.getCategoryId(), c == null ? null : c.getCode(), c == null ? null : c.getLabelEn(),
                c == null ? null : c.getLabelTe(), c != null && c.isWater(), e.getVendorId(), v == null ? null : v.getName(), e.getPayeeName(),
                e.getIncurredDate(), e.getAmount(), e.getPaidTotal(), e.outstanding(), e.getDescription(), e.getNotes(), e.getStatus(),
                e.getCreatedBy(), e.getSubmittedBy(), e.getSubmittedAt(), e.getApprovedBy(), e.getApprovedAt(), e.getDecisionReason(), tv,
                pays.stream().map(p -> new PaymentView(p.getId(), p.getAccountId(), p.getAmount(), p.getPaidOn(), p.getMethod(),
                        p.getReference(), p.getStatus(), p.getReversalReason())).toList(),
                att, e.getVersion());
    }

    /** Derived unit price, rounded half-up to 4 decimals (a rate, not a money amount). */
    public static BigDecimal perLitre(BigDecimal amount, long litres) {
        return litres <= 0 ? null : amount.divide(BigDecimal.valueOf(litres), 4, RoundingMode.HALF_UP);
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

}
