package com.mananivaas.cashbook;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/**
 * One actual money movement on one account. Append-only: Hibernate never updates it and a database
 * trigger rejects UPDATE/DELETE. Corrections are new entries with {@code reversalOf} set.
 */
@Entity
@Immutable
@Table(name = "cashbook_entries")
public class CashbookEntry extends TenantEntity {

    public enum SourceType { ACCOUNT_OPENING, PAYMENT, TRANSFER, REVERSAL, SETTLEMENT, EXPENSE_PAYMENT }

    /**
     * Income: RECEIPT, RECEIPT_REVERSAL, REFUND, CHARGEBACK (negative). Expense: EXPENSE_PAYMENT, EXPENSE_PAYMENT_REVERSAL
     * (positive), GATEWAY_FEE.
     * Internal movements excluded from income/expense: TRANSFER_*, SETTLEMENT_* (clearing -> bank).
     * Baseline, never income: OPENING_BALANCE.
     */
    public enum Kind { OPENING_BALANCE, RECEIPT, RECEIPT_REVERSAL, TRANSFER_OUT, TRANSFER_IN,
        REFUND, CHARGEBACK, GATEWAY_FEE, SETTLEMENT_OUT, SETTLEMENT_IN, EXPENSE_PAYMENT, EXPENSE_PAYMENT_REVERSAL }

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false)
    private SourceType sourceType;

    @Column(name = "source_id", nullable = false)
    private UUID sourceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_kind", nullable = false)
    private Kind eventKind;

    @Column(name = "amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    @Column(name = "reversal_of")
    private UUID reversalOf;

    @Column(name = "description")
    private String description;

    protected CashbookEntry() {
    }

    public CashbookEntry(UUID apartmentId, UUID accountId, SourceType sourceType, UUID sourceId, Kind eventKind,
                         BigDecimal amount, LocalDate effectiveDate, UUID reversalOf, String description, UUID createdBy) {
        super(apartmentId, createdBy);
        this.accountId = accountId;
        this.sourceType = sourceType;
        this.sourceId = sourceId;
        this.eventKind = eventKind;
        this.amount = amount;
        this.effectiveDate = effectiveDate;
        this.reversalOf = reversalOf;
        this.description = description;
    }

    public UUID getAccountId() { return accountId; }
    public SourceType getSourceType() { return sourceType; }
    public UUID getSourceId() { return sourceId; }
    public Kind getEventKind() { return eventKind; }
    public BigDecimal getAmount() { return amount; }
    public LocalDate getEffectiveDate() { return effectiveDate; }
    public UUID getReversalOf() { return reversalOf; }
    public String getDescription() { return description; }
}
