package com.mananivaas.payments;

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

/**
 * Money received for a flat. Payment status is tracked separately from invoice status (spec §2).
 * Manual payments start PENDING_CONFIRMATION and affect dues and the cashbook only once CONFIRMED.
 */
@Entity
@Table(name = "payments")
public class Payment extends TenantEntity {

    public enum Method { CASH, UPI, BANK_TRANSFER, CHEQUE, ONLINE }

    public enum Status { PENDING_CONFIRMATION, CONFIRMED, REJECTED, REVERSED, PARTIALLY_REFUNDED, REFUNDED }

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

    @Column(name = "order_id", updatable = false)
    private UUID orderId;

    @Column(name = "provider", updatable = false)
    private String provider;

    @Column(name = "external_payment_id", updatable = false)
    private String externalPaymentId;

    @Column(name = "refunded_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal refundedAmount = new BigDecimal("0.00");

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Payment() {
    }

    /** An online capture, confirmed by a verified provider event (no human confirmer). */
    public static Payment online(UUID apartmentId, UUID flatId, String number, BigDecimal amount, UUID orderId, String provider,
                                 String externalPaymentId, LocalDate paidOn, UUID clearingAccountId, BigDecimal unallocated,
                                 UUID orderCreatedBy, Instant capturedAt) {
        Payment p = new Payment(apartmentId, flatId, number, amount, Method.ONLINE, externalPaymentId, externalPaymentId,
                paidOn, clearingAccountId, null, unallocated, orderCreatedBy);
        p.orderId = orderId;
        p.provider = provider;
        p.externalPaymentId = externalPaymentId;
        p.status = Status.CONFIRMED;
        p.confirmedAt = capturedAt;
        return p;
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

    /** Money still held for the flat: amount less processed refunds/chargebacks. */
    public BigDecimal netAmount() {
        return amount.subtract(refundedAmount);
    }

    /** Records a processed refund or chargeback; status follows the remaining net amount. */
    public void recordRefund(BigDecimal refunded, boolean chargeback) {
        this.refundedAmount = refundedAmount.add(refunded);
        if (netAmount().signum() == 0) {
            this.status = chargeback ? Status.REVERSED : Status.REFUNDED;
        } else {
            this.status = Status.PARTIALLY_REFUNDED;
        }
    }

    /** Confirmed money the society still holds (refundable / creditable). */
    public boolean holdsMoney() {
        return status == Status.CONFIRMED || status == Status.PARTIALLY_REFUNDED;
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
    public UUID getOrderId() { return orderId; }
    public String getProvider() { return provider; }
    public String getExternalPaymentId() { return externalPaymentId; }
    public BigDecimal getRefundedAmount() { return refundedAmount; }
}
