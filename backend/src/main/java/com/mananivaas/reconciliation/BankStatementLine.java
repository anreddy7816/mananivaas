package com.mananivaas.reconciliation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/** One bank statement line (signed: credits positive). The fingerprint makes overlapping imports idempotent. */
@Entity
@Table(name = "bank_statement_lines")
public class BankStatementLine extends TenantEntity {

    public enum MatchingStatus { UNMATCHED, SUGGESTED, AMBIGUOUS, MATCHED, IGNORED }

    @Column(name = "import_id", nullable = false, updatable = false)
    private UUID importId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "txn_date", nullable = false, updatable = false)
    private LocalDate txnDate;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "bank_ref", updatable = false)
    private String bankRef;

    @Column(name = "description", updatable = false)
    private String description;

    @Column(name = "fingerprint", nullable = false, updatable = false)
    private String fingerprint;

    @Enumerated(EnumType.STRING)
    @Column(name = "matching_status", nullable = false)
    private MatchingStatus matchingStatus = MatchingStatus.UNMATCHED;

    @Column(name = "suggested_entry_id")
    private UUID suggestedEntryId;

    @Column(name = "ignore_reason")
    private String ignoreReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected BankStatementLine() {
    }

    public BankStatementLine(UUID apartmentId, UUID importId, UUID accountId, int lineNo, LocalDate txnDate, BigDecimal amount,
                             String bankRef, String description, String fingerprint, UUID createdBy) {
        super(apartmentId, createdBy);
        this.importId = importId;
        this.accountId = accountId;
        this.lineNo = lineNo;
        this.txnDate = txnDate;
        this.amount = amount;
        this.bankRef = bankRef;
        this.description = description;
        this.fingerprint = fingerprint;
    }

    public void suggest(MatchingStatus status, UUID entryId) {
        this.matchingStatus = status;
        this.suggestedEntryId = entryId;
    }

    public void markMatched() {
        this.matchingStatus = MatchingStatus.MATCHED;
    }

    public void ignore(String reason) {
        this.matchingStatus = MatchingStatus.IGNORED;
        this.ignoreReason = reason;
        this.suggestedEntryId = null;
    }

    public boolean isOpen() {
        return matchingStatus != MatchingStatus.MATCHED && matchingStatus != MatchingStatus.IGNORED;
    }

    public UUID getImportId() { return importId; }
    public UUID getAccountId() { return accountId; }
    public int getLineNo() { return lineNo; }
    public LocalDate getTxnDate() { return txnDate; }
    public BigDecimal getAmount() { return amount; }
    public String getBankRef() { return bankRef; }
    public String getDescription() { return description; }
    public String getFingerprint() { return fingerprint; }
    public MatchingStatus getMatchingStatus() { return matchingStatus; }
    public UUID getSuggestedEntryId() { return suggestedEntryId; }
    public String getIgnoreReason() { return ignoreReason; }
}
