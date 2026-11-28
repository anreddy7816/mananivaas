package com.mananivaas.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * An issued bill. The original total never changes; corrections are adjustments and payments are
 * allocations, both reflected in running totals that are changed only under a row lock and guarded
 * by database check constraints.
 */
@Entity
@Table(name = "invoices")
public class Invoice extends TenantEntity {

    public enum Type { MAINTENANCE, ARREARS }

    public enum Status { ISSUED, PARTIALLY_PAID, PAID }

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "period", nullable = false, updatable = false)
    private LocalDate period;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false)
    private Type type;

    @Column(name = "number", nullable = false, updatable = false)
    private String number;

    @Column(name = "issue_date", nullable = false, updatable = false)
    private LocalDate issueDate;

    @Column(name = "due_date", nullable = false, updatable = false)
    private LocalDate dueDate;

    @Column(name = "total", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal total;

    @Column(name = "adjustments_total", nullable = false, precision = 19, scale = 2)
    private BigDecimal adjustmentsTotal = Money.ZERO;

    @Column(name = "paid_total", nullable = false, precision = 19, scale = 2)
    private BigDecimal paidTotal = Money.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.ISSUED;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rule_snapshot", nullable = false, updatable = false)
    private String ruleSnapshot;

    @Column(name = "responsible_membership_id", updatable = false)
    private UUID responsibleMembershipId;

    @Column(name = "billing_run_id", updatable = false)
    private UUID billingRunId;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Invoice() {
    }

    public Invoice(UUID apartmentId, UUID flatId, LocalDate period, Type type, String number, LocalDate issueDate,
                   LocalDate dueDate, BigDecimal total, String ruleSnapshot, UUID responsibleMembershipId,
                   UUID billingRunId, UUID createdBy) {
        super(apartmentId, createdBy);
        this.flatId = flatId;
        this.period = period;
        this.type = type;
        this.number = number;
        this.issueDate = issueDate;
        this.dueDate = dueDate;
        this.total = total;
        this.ruleSnapshot = ruleSnapshot;
        this.responsibleMembershipId = responsibleMembershipId;
        this.billingRunId = billingRunId;
    }

    public BigDecimal amountDue() {
        return total.add(adjustmentsTotal);
    }

    public BigDecimal outstanding() {
        return amountDue().subtract(paidTotal);
    }

    /** Caller must hold a row lock on this invoice. */
    public void applyPayment(BigDecimal amount) {
        if (amount.signum() <= 0 || amount.compareTo(outstanding()) > 0) {
            throw ApiException.conflict("ALLOCATION_EXCEEDS_OUTSTANDING",
                    "Invoice " + number + " has only " + outstanding().toPlainString() + " outstanding");
        }
        paidTotal = paidTotal.add(amount);
        refreshStatus();
    }

    public void reversePayment(BigDecimal amount) {
        if (amount.signum() <= 0 || amount.compareTo(paidTotal) > 0) {
            throw new IllegalStateException("Reversal larger than paid amount on " + number);
        }
        paidTotal = paidTotal.subtract(amount);
        refreshStatus();
    }

    /** Positive = debit (more due), negative = credit. A credit may not exceed what is outstanding. */
    public void applyAdjustment(BigDecimal signedAmount) {
        if (signedAmount.signum() < 0 && signedAmount.negate().compareTo(outstanding()) > 0) {
            throw ApiException.unprocessable("ADJUSTMENT_EXCEEDS_OUTSTANDING",
                    "A credit cannot exceed the outstanding amount (" + outstanding().toPlainString() + ")");
        }
        adjustmentsTotal = adjustmentsTotal.add(signedAmount);
        refreshStatus();
    }

    private void refreshStatus() {
        if (outstanding().signum() == 0) {
            status = Status.PAID;
        } else if (paidTotal.signum() > 0) {
            status = Status.PARTIALLY_PAID;
        } else {
            status = Status.ISSUED;
        }
    }

    public UUID getFlatId() { return flatId; }
    public LocalDate getPeriod() { return period; }
    public Type getType() { return type; }
    public String getNumber() { return number; }
    public LocalDate getIssueDate() { return issueDate; }
    public LocalDate getDueDate() { return dueDate; }
    public BigDecimal getTotal() { return total; }
    public BigDecimal getAdjustmentsTotal() { return adjustmentsTotal; }
    public BigDecimal getPaidTotal() { return paidTotal; }
    public Status getStatus() { return status; }
    public String getRuleSnapshot() { return ruleSnapshot; }
    public UUID getResponsibleMembershipId() { return responsibleMembershipId; }
    public UUID getBillingRunId() { return billingRunId; }
    public Long getVersion() { return version; }
}
