package com.mananivaas.receipts;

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
 * Proof of a confirmed payment, numbered per society. Issued only after manual confirmation or a
 * verified capture. Reversed or refunded receipts stay, clearly marked (spec §2).
 * The PDF is rendered on demand from database records, so it always reflects the current status.
 */
@Entity
@Table(name = "receipts")
public class Receipt extends TenantEntity {

    public enum Status { ISSUED, PARTIALLY_REFUNDED, REVERSED }

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "receipt_no", nullable = false, updatable = false)
    private String receiptNo;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.ISSUED;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected Receipt() {
    }

    public Receipt(UUID apartmentId, UUID paymentId, String receiptNo, Instant issuedAt, UUID createdBy) {
        super(apartmentId, createdBy);
        this.paymentId = paymentId;
        this.receiptNo = receiptNo;
        this.issuedAt = issuedAt;
    }

    public void setStatus(Status status) { this.status = status; }

    public UUID getPaymentId() { return paymentId; }
    public String getReceiptNo() { return receiptNo; }
    public Instant getIssuedAt() { return issuedAt; }
    public Status getStatus() { return status; }
}
