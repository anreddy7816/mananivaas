package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A refund, chargeback or manual reversal. Effects on invoices and the cashbook happen only when it
 * is PROCESSED (for refunds: when the provider confirms).
 */
@Entity
@Table(name = "payment_reversals")
public class PaymentReversal extends TenantEntity {

    public enum Type { REFUND, CHARGEBACK, MANUAL_REVERSAL }

    public enum Status { PENDING, PROCESSED, FAILED }

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false)
    private Type type;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status;

    @Column(name = "external_ref")
    private String externalRef;

    @Column(name = "reason", nullable = false, updatable = false)
    private String reason;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PaymentReversal() {
    }

    public PaymentReversal(UUID apartmentId, UUID paymentId, Type type, BigDecimal amount, Status status, String externalRef,
                           String reason, UUID createdBy) {
        super(apartmentId, createdBy);
        this.paymentId = paymentId;
        this.type = type;
        this.amount = amount;
        this.status = status;
        this.externalRef = externalRef;
        this.reason = reason;
    }

    public void attachExternal(String ref) { this.externalRef = ref; }

    public void markProcessed(Instant at) {
        this.status = Status.PROCESSED;
        this.processedAt = at;
    }

    public void markFailed() { this.status = Status.FAILED; }

    public UUID getPaymentId() { return paymentId; }
    public Type getType() { return type; }
    public BigDecimal getAmount() { return amount; }
    public Status getStatus() { return status; }
    public String getExternalRef() { return externalRef; }
    public String getReason() { return reason; }
    public Instant getProcessedAt() { return processedAt; }
}
