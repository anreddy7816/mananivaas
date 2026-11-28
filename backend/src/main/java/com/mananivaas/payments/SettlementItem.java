package com.mananivaas.payments;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** A capture or refund included in a recorded settlement. Each is settled at most once (unique index). */
@Entity
@Immutable
@Table(name = "settlement_items")
public class SettlementItem extends TenantEntity {

    public enum Kind { PAYMENT, REFUND }

    @Column(name = "settlement_id", nullable = false)
    private UUID settlementId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false)
    private Kind kind;

    @Column(name = "payment_id")
    private UUID paymentId;

    @Column(name = "reversal_id")
    private UUID reversalId;

    @Column(name = "amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    protected SettlementItem() {
    }

    public SettlementItem(UUID apartmentId, UUID settlementId, Kind kind, UUID paymentId, UUID reversalId, BigDecimal amount) {
        super(apartmentId, null);
        this.settlementId = settlementId;
        this.kind = kind;
        this.paymentId = paymentId;
        this.reversalId = reversalId;
        this.amount = amount;
    }

    public UUID getSettlementId() { return settlementId; }
    public Kind getKind() { return kind; }
    public UUID getPaymentId() { return paymentId; }
    public UUID getReversalId() { return reversalId; }
    public BigDecimal getAmount() { return amount; }
}
