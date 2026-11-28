package com.mananivaas.expenses;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * An expense of the society (spec §2): DRAFT -> SUBMITTED -> APPROVED -> PARTIALLY_PAID / PAID, or
 * REJECTED. Approval and payment are separate events; payments are {@link ExpensePayment} rows.
 * Only drafts are editable. An approved expense with no active payment can be VOIDED with a reason.
 */
@Entity
@Table(name = "expenses")
public class Expense extends TenantEntity {

    public enum Status { DRAFT, SUBMITTED, APPROVED, PARTIALLY_PAID, PAID, REJECTED, VOIDED }

    @Column(name = "number", nullable = false, updatable = false)
    private String number;

    @Column(name = "category_id", nullable = false)
    private UUID categoryId;

    @Column(name = "vendor_id")
    private UUID vendorId;

    @Column(name = "payee_name")
    private String payeeName;

    @Column(name = "incurred_date", nullable = false)
    private LocalDate incurredDate;

    @Column(name = "amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "description", nullable = false)
    private String description;

    @Column(name = "notes")
    private String notes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.DRAFT;

    @Column(name = "paid_total", nullable = false, precision = 19, scale = 2)
    private BigDecimal paidTotal = new BigDecimal("0.00");

    @Column(name = "submitted_by")
    private UUID submittedBy;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "approved_by")
    private UUID approvedBy;

    @Column(name = "approved_at")
    private Instant approvedAt;

    @Column(name = "decision_reason")
    private String decisionReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Expense() {
    }

    public Expense(UUID apartmentId, String number, UUID categoryId, UUID vendorId, String payeeName, LocalDate incurredDate,
                   BigDecimal amount, String description, String notes, UUID createdBy) {
        super(apartmentId, createdBy);
        this.number = number;
        edit(categoryId, vendorId, payeeName, incurredDate, amount, description, notes);
    }

    public void edit(UUID categoryId, UUID vendorId, String payeeName, LocalDate incurredDate, BigDecimal amount,
                     String description, String notes) {
        this.categoryId = categoryId;
        this.vendorId = vendorId;
        this.payeeName = payeeName;
        this.incurredDate = incurredDate;
        this.amount = amount;
        this.description = description;
        this.notes = notes;
    }

    public void submit(UUID by, Instant at) {
        require(Status.DRAFT, "Only drafts can be submitted");
        this.status = Status.SUBMITTED;
        this.submittedBy = by;
        this.submittedAt = at;
    }

    public void approve(UUID by, Instant at) {
        require(Status.SUBMITTED, "Only submitted expenses can be approved");
        this.status = Status.APPROVED;
        this.approvedBy = by;
        this.approvedAt = at;
    }

    public void reject(UUID by, Instant at, String reason) {
        require(Status.SUBMITTED, "Only submitted expenses can be rejected");
        this.status = Status.REJECTED;
        this.approvedBy = by;
        this.approvedAt = at;
        this.decisionReason = reason;
    }

    public void voidExpense(String reason) {
        boolean voidable = status == Status.DRAFT || status == Status.SUBMITTED || (status == Status.APPROVED && paidTotal.signum() == 0);
        if (!voidable) {
            throw ApiException.unprocessable("INVALID_EXPENSE_STATE", "Only unpaid expenses can be voided; reverse the payments first");
        }
        this.status = Status.VOIDED;
        this.decisionReason = reason;
    }

    /** Caller holds the row lock. */
    public void applyPayment(BigDecimal paid) {
        if (status != Status.APPROVED && status != Status.PARTIALLY_PAID) {
            throw ApiException.unprocessable("EXPENSE_NOT_APPROVED", "Only approved expenses can be paid");
        }
        if (paid.compareTo(outstanding()) > 0) {
            throw ApiException.unprocessable("PAYMENT_EXCEEDS_EXPENSE", "Only " + outstanding().toPlainString() + " remains to be paid");
        }
        paidTotal = paidTotal.add(paid);
        status = paidTotal.compareTo(amount) == 0 ? Status.PAID : Status.PARTIALLY_PAID;
    }

    public void reversePayment(BigDecimal reversed) {
        paidTotal = paidTotal.subtract(reversed);
        status = paidTotal.signum() == 0 ? Status.APPROVED : Status.PARTIALLY_PAID;
    }

    public BigDecimal outstanding() {
        return amount.subtract(paidTotal);
    }

    public boolean approved() {
        return status == Status.APPROVED || status == Status.PARTIALLY_PAID || status == Status.PAID;
    }

    private void require(Status expected, String message) {
        if (status != expected) {
            throw ApiException.unprocessable("INVALID_EXPENSE_STATE", message);
        }
    }

    public String getNumber() { return number; }
    public UUID getCategoryId() { return categoryId; }
    public UUID getVendorId() { return vendorId; }
    public String getPayeeName() { return payeeName; }
    public LocalDate getIncurredDate() { return incurredDate; }
    public BigDecimal getAmount() { return amount; }
    public String getDescription() { return description; }
    public String getNotes() { return notes; }
    public Status getStatus() { return status; }
    public BigDecimal getPaidTotal() { return paidTotal; }
    public UUID getSubmittedBy() { return submittedBy; }
    public Instant getSubmittedAt() { return submittedAt; }
    public UUID getApprovedBy() { return approvedBy; }
    public Instant getApprovedAt() { return approvedAt; }
    public String getDecisionReason() { return decisionReason; }
    public Long getVersion() { return version; }
}
