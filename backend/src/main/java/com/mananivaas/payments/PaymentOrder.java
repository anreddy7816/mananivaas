package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * An intent to pay online for selected invoices. The server fixes the amount. Only a verified
 * provider event turns it into a payment; a browser redirect never does (spec §7).
 *
 * <p>Status precedence: PAID is final. FAILED and EXPIRED can still become PAID when a delayed or
 * out-of-order capture arrives, because the money was actually taken.
 */
@Entity
@Table(name = "payment_orders")
public class PaymentOrder extends TenantEntity {

    public enum Status { CREATED, PAID, FAILED, EXPIRED }

    @Column(name = "number", nullable = false, updatable = false)
    private String number;

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "gateway_account_id", nullable = false, updatable = false)
    private UUID gatewayAccountId;

    @Column(name = "provider", nullable = false, updatable = false)
    private String provider;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, updatable = false)
    private String currency = "INR";

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "invoice_ids", nullable = false, updatable = false)
    private List<UUID> invoiceIds;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.CREATED;

    @Column(name = "external_order_id")
    private String externalOrderId;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, updatable = false)
    private String requestHash;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PaymentOrder() {
    }

    public PaymentOrder(UUID apartmentId, String number, UUID flatId, UUID gatewayAccountId, String provider, BigDecimal amount,
                        List<UUID> invoiceIds, String idempotencyKey, String requestHash, Instant expiresAt, UUID createdBy) {
        super(apartmentId, createdBy);
        this.number = number;
        this.flatId = flatId;
        this.gatewayAccountId = gatewayAccountId;
        this.provider = provider;
        this.amount = amount;
        this.invoiceIds = List.copyOf(invoiceIds);
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.expiresAt = expiresAt;
    }

    public void attachExternal(String externalOrderId) {
        this.externalOrderId = externalOrderId;
    }

    public void markPaid(Instant at) {
        this.status = Status.PAID;
        this.paidAt = at;
        this.failureReason = null;
    }

    /** Ignored once paid (a late failure never undoes a capture). */
    public void markFailed(String reason) {
        if (status == Status.CREATED) {
            this.status = Status.FAILED;
            this.failureReason = reason;
        }
    }

    public void markExpired() {
        if (status == Status.CREATED || status == Status.FAILED) {
            this.status = Status.EXPIRED;
        }
    }

    public String getNumber() { return number; }
    public UUID getFlatId() { return flatId; }
    public UUID getGatewayAccountId() { return gatewayAccountId; }
    public String getProvider() { return provider; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public List<UUID> getInvoiceIds() { return invoiceIds; }
    public Status getStatus() { return status; }
    public String getExternalOrderId() { return externalOrderId; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public String getFailureReason() { return failureReason; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getPaidAt() { return paidAt; }
    public Long getVersion() { return version; }
}
