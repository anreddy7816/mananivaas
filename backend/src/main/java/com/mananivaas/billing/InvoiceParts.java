package com.mananivaas.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Immutable rows that belong to invoices. */
public final class InvoiceParts {
    private InvoiceParts() {
    }

    @Entity
    @Immutable
    @Table(name = "invoice_items")
    public static class InvoiceItem extends TenantEntity {
        @Column(name = "invoice_id", nullable = false)
        private UUID invoiceId;
        @Column(name = "description_key", nullable = false)
        private String descriptionKey;
        @Column(name = "amount", nullable = false, precision = 19, scale = 2)
        private BigDecimal amount;
        @Column(name = "type", nullable = false)
        private String type = "CHARGE";

        protected InvoiceItem() {
        }

        public InvoiceItem(UUID apartmentId, UUID invoiceId, String descriptionKey, BigDecimal amount, UUID createdBy) {
            super(apartmentId, createdBy);
            this.invoiceId = invoiceId;
            this.descriptionKey = descriptionKey;
            this.amount = amount;
        }

        public UUID getInvoiceId() { return invoiceId; }
        public String getDescriptionKey() { return descriptionKey; }
        public BigDecimal getAmount() { return amount; }
    }

    @Entity
    @Immutable
    @Table(name = "invoice_adjustments")
    public static class InvoiceAdjustment extends TenantEntity {
        @Column(name = "invoice_id", nullable = false)
        private UUID invoiceId;
        @Column(name = "amount", nullable = false, precision = 19, scale = 2)
        private BigDecimal amount;
        @Column(name = "reason", nullable = false)
        private String reason;
        @Column(name = "approved_by", nullable = false)
        private UUID approvedBy;

        protected InvoiceAdjustment() {
        }

        public InvoiceAdjustment(UUID apartmentId, UUID invoiceId, BigDecimal amount, String reason, UUID approvedBy) {
            super(apartmentId, approvedBy);
            this.invoiceId = invoiceId;
            this.amount = amount;
            this.reason = reason;
            this.approvedBy = approvedBy;
        }

        public UUID getInvoiceId() { return invoiceId; }
        public BigDecimal getAmount() { return amount; }
        public String getReason() { return reason; }
        public UUID getApprovedBy() { return approvedBy; }
    }

    @Entity
    @Immutable
    @Table(name = "billing_runs")
    public static class BillingRun extends TenantEntity {
        @Column(name = "period", nullable = false)
        private LocalDate period;
        @Column(name = "invoice_type", nullable = false)
        private String invoiceType;
        @Column(name = "rule_id")
        private UUID ruleId;
        @Column(name = "invoices_created", nullable = false)
        private int invoicesCreated;
        @Column(name = "total_amount", nullable = false, precision = 19, scale = 2)
        private BigDecimal totalAmount;

        protected BillingRun() {
        }

        public BillingRun(UUID apartmentId, LocalDate period, String invoiceType, UUID ruleId, int invoicesCreated,
                          BigDecimal totalAmount, UUID createdBy) {
            super(apartmentId, createdBy);
            this.period = period;
            this.invoiceType = invoiceType;
            this.ruleId = ruleId;
            this.invoicesCreated = invoicesCreated;
            this.totalAmount = totalAmount;
        }

        public LocalDate getPeriod() { return period; }
        public int getInvoicesCreated() { return invoicesCreated; }
        public BigDecimal getTotalAmount() { return totalAmount; }
    }
}
