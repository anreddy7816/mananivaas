package com.mananivaas.payments;

import java.math.BigDecimal;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * Part of a payment applied to an invoice. PLANNED while the payment awaits confirmation, APPLIED once
 * it counts against the invoice, VOIDED if the payment is rejected, REVERSED if it is reversed.
 */
@Entity
@Table(name = "payment_allocations")
public class PaymentAllocation extends TenantEntity {

    public enum Status { PLANNED, APPLIED, VOIDED, REVERSED }

    @Column(name = "payment_id", nullable = false, updatable = false)
    private UUID paymentId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status;

    protected PaymentAllocation() {
    }

    public PaymentAllocation(UUID apartmentId, UUID paymentId, UUID invoiceId, BigDecimal amount, Status status, UUID createdBy) {
        super(apartmentId, createdBy);
        this.paymentId = paymentId;
        this.invoiceId = invoiceId;
        this.amount = amount;
        this.status = status;
    }

    public UUID getPaymentId() { return paymentId; }
    public UUID getInvoiceId() { return invoiceId; }
    public BigDecimal getAmount() { return amount; }
    public Status getStatus() { return status; }

    public void setStatus(Status status) { this.status = status; }
}
