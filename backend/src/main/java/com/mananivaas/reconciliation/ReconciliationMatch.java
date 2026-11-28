package com.mananivaas.reconciliation;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

/** Confirmed link between a bank line and a cashbook entry. A cashbook entry is matched at most once. */
@Entity
@Immutable
@Table(name = "reconciliation_matches")
public class ReconciliationMatch extends TenantEntity {

    @Column(name = "bank_line_id", nullable = false)
    private UUID bankLineId;

    @Column(name = "cashbook_entry_id", nullable = false)
    private UUID cashbookEntryId;

    @Column(name = "matched_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal matchedAmount;

    @Column(name = "approved_by", nullable = false)
    private UUID approvedBy;

    protected ReconciliationMatch() {
    }

    public ReconciliationMatch(UUID apartmentId, UUID bankLineId, UUID cashbookEntryId, BigDecimal matchedAmount, UUID approvedBy) {
        super(apartmentId, approvedBy);
        this.bankLineId = bankLineId;
        this.cashbookEntryId = cashbookEntryId;
        this.matchedAmount = matchedAmount;
        this.approvedBy = approvedBy;
    }

    public UUID getBankLineId() { return bankLineId; }
    public UUID getCashbookEntryId() { return cashbookEntryId; }
    public BigDecimal getMatchedAmount() { return matchedAmount; }
    public UUID getApprovedBy() { return approvedBy; }
}
