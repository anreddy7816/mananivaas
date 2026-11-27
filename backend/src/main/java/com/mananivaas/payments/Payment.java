package com.mananivaas.payments;

import com.mananivaas.common.persistence.TenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Money received for a flat. Payment status is tracked separately from invoice status (spec §2).
 * Manual payments start PENDING_CONFIRMATION and affect dues and the cashbook only once CONFIRMED.
 */
@Entity
@Table(name = "payments")
public class Payment extends TenantEntity {

    public enum Method { CASH, UPI, BANK_TRANSFER, CHEQUE }

    public enum Status { PENDING_CONFIRMATION, CONFIRMED, REJECTED, REVERSED }

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "number", nullable = false, updatable = false)
    private String number;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(name = "method", nullable = false, updatable = false)
    private Method method;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.PENDING_CONFIRMATION;

    @Column(name = "reference", updatable = false)
    private String reference;

    @Column(name = "reference_normalized", updatable = false)
    private String referenceNormalized;

    @Column(name = "paid_on", nullable = false, updatable = false)
    private LocalDate paidOn;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "evidence_note", updatable = false)
    private String evidenceNote;

    @Column(name = "unallocated_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal unallocatedAmount;

    @Column(name = "recorded_by", nullable = false, updatable = false)
    private UUID recordedBy;

    @Column(name = "confirmed_by")
    private UUID confirmedBy;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "rejection_reason")
    private String rejectionReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Payment() {
    }

    public Payment(UUID apartmentId, UUID flatId, String number, BigDecimal amount, Method method, String reference,
                   String referenceNormalized, LocalDate paidOn, UUID accountId, String evidenceNote,
                   BigDecimal unallocatedAmount, UUID recordedBy) {
        super(apartmentId, recordedBy);
        this.flatId = flatId;
        this.number = number;
        this.amount = amount;
        this.method = method;
        this.reference = reference;
        this.referenceNormalized = referenceNormalized;
        this.paidOn = paidOn;
        this.accountId = accountId;
        this.evidenceNote = evidenceNote;
        this.unallocatedAmount = unallocatedAmount;
        this.recordedBy = recordedBy;
    }

    public void confirm(UUID by, Instant at) {
        this.status = Status.CONFIRMED;
        this.confirmedBy = by;
        this.confirmedAt = at;
    }

    public void reject(String reason) {
        this.status = Status.REJECTED;
        this.rejectionReason = reason;
    }

    public void markReversed(String reason) {
        this.status = Status.REVERSED;
        this.rejectionReason = reason;
    }

    public void consumeCredit(BigDecimal used) {
        this.unallocatedAmount = unallocatedAmount.subtract(used);
    }

    public UUID getFlatId() { return flatId; }
    public String getNumber() { return number; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public Method getMethod() { return method; }
    public Status getStatus() { return status; }
    public String getReference() { return reference; }
    public LocalDate getPaidOn() { return paidOn; }
    public UUID getAccountId() { return accountId; }
    public String getEvidenceNote() { return evidenceNote; }
    public BigDecimal getUnallocatedAmount() { return unallocatedAmount; }
    public UUID getRecordedBy() { return recordedBy; }
    public UUID getConfirmedBy() { return confirmedBy; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public String getRejectionReason() { return rejectionReason; }
    public Long getVersion() { return version; }
}
