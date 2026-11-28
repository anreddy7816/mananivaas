package com.mananivaas.reconciliation;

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
 * An uploaded bank statement. The preview stores the raw rows and the explicit column mapping and
 * writes no statement lines; commit re-parses from these stored rows, never from client input.
 */
@Entity
@Table(name = "bank_imports")
public class BankImport extends TenantEntity {

    public enum Status { PREVIEWED, COMMITTED }

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "file_hash", nullable = false, updatable = false)
    private String fileHash;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "mapping", nullable = false, updatable = false)
    private BankStatementParser.Mapping mapping;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_rows", nullable = false, updatable = false)
    private List<List<String>> rawRows;

    @Column(name = "total_rows", nullable = false)
    private int totalRows;

    @Column(name = "error_rows", nullable = false)
    private int errorRows;

    @Column(name = "duplicate_rows", nullable = false)
    private int duplicateRows;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.PREVIEWED;

    @Column(name = "committed_at")
    private Instant committedAt;

    @Column(name = "committed_by")
    private UUID committedBy;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected BankImport() {
    }

    public BankImport(UUID apartmentId, UUID accountId, String fileName, String fileHash, BankStatementParser.Mapping mapping,
                      List<List<String>> rawRows, int totalRows, int errorRows, int duplicateRows, UUID createdBy) {
        super(apartmentId, createdBy);
        this.accountId = accountId;
        this.fileName = fileName;
        this.fileHash = fileHash;
        this.mapping = mapping;
        this.rawRows = rawRows;
        this.totalRows = totalRows;
        this.errorRows = errorRows;
        this.duplicateRows = duplicateRows;
    }

    public void markCommitted(UUID by, Instant at, int duplicates) {
        this.status = Status.COMMITTED;
        this.committedBy = by;
        this.committedAt = at;
        this.duplicateRows = duplicates;
    }

    public UUID getAccountId() { return accountId; }
    public String getFileName() { return fileName; }
    public String getFileHash() { return fileHash; }
    public BankStatementParser.Mapping getMapping() { return mapping; }
    public List<List<String>> getRawRows() { return rawRows; }
    public int getTotalRows() { return totalRows; }
    public int getErrorRows() { return errorRows; }
    public int getDuplicateRows() { return duplicateRows; }
    public Status getStatus() { return status; }
    public Instant getCommittedAt() { return committedAt; }
}
