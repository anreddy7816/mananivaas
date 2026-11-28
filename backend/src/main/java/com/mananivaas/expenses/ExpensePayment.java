package com.mananivaas.expenses;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** Money paid out for an approved expense from one account. Corrections are reversals, never deletions. */
@Entity
@Table(name = "expense_payments")
public class ExpensePayment extends TenantEntity {

    public enum Method { CASH, UPI, BANK_TRANSFER, CHEQUE }

    public enum Status { PAID, REVERSED }

    @Column(name = "expense_id", nullable = false, updatable = false)
    private UUID expenseId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "paid_on", nullable = false, updatable = false)
    private LocalDate paidOn;

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, updatable = false)
    private Method method;

    @Column(name = "reference", updatable = false)
    private String reference;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.PAID;

    @Column(name = "reversal_reason")
    private String reversalReason;

    @Column(name = "reversed_by")
    private UUID reversedBy;

    @Column(name = "reversed_at")
    private Instant reversedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected ExpensePayment() {
    }

    public ExpensePayment(UUID apartmentId, UUID expenseId, UUID accountId, BigDecimal amount, LocalDate paidOn, Method method,
                          String reference, UUID createdBy) {
        super(apartmentId, createdBy);
        this.expenseId = expenseId;
        this.accountId = accountId;
        this.amount = amount;
        this.paidOn = paidOn;
        this.method = method;
        this.reference = reference;
    }

    public void reverse(UUID by, Instant at, String reason) {
        this.status = Status.REVERSED;
        this.reversedBy = by;
        this.reversedAt = at;
        this.reversalReason = reason;
    }

    public UUID getExpenseId() { return expenseId; }
    public UUID getAccountId() { return accountId; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getPaidOn() { return paidOn; }
    public Method getMethod() { return method; }
    public String getReference() { return reference; }
    public Status getStatus() { return status; }
    public String getReversalReason() { return reversalReason; }
    public Instant getReversedAt() { return reversedAt; }
}
