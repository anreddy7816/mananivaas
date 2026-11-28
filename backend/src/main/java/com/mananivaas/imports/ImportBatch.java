package com.mananivaas.imports;

import java.time.Instant;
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

@Entity
@Table(name = "import_batches")
public class ImportBatch extends TenantEntity {

    public enum Status { PREVIEWED, COMMITTED, FAILED }

    @Column(name = "kind", nullable = false, updatable = false)
    private String kind = "FLATS_MEMBERS";

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "file_hash", nullable = false, updatable = false)
    private String fileHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.PREVIEWED;

    @Column(name = "total_rows", nullable = false)
    private int totalRows;

    @Column(name = "error_rows", nullable = false)
    private int errorRows;

    /** Raw rows + headers as parsed; commit re-validates from these, never from client input. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rows_json", nullable = false)
    private String rowsJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "errors_json", nullable = false)
    private String errorsJson;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "committed_at")
    private Instant committedAt;

    @Column(name = "committed_by")
    private UUID committedBy;

    protected ImportBatch() {
    }

    public ImportBatch(UUID apartmentId, String fileName, String fileHash, int totalRows, int errorRows,
                       String rowsJson, String errorsJson, UUID createdBy) {
        super(apartmentId, createdBy);
        this.fileName = fileName;
        this.fileHash = fileHash;
        this.totalRows = totalRows;
        this.errorRows = errorRows;
        this.rowsJson = rowsJson;
        this.errorsJson = errorsJson;
    }

    public void markCommitted(UUID by, Instant at) {
        this.status = Status.COMMITTED;
        this.committedBy = by;
        this.committedAt = at;
    }

    public void updateErrors(int errorRows, String errorsJson) {
        this.errorRows = errorRows;
        this.errorsJson = errorsJson;
    }

    public String getFileName() { return fileName; }
    public String getFileHash() { return fileHash; }
    public Status getStatus() { return status; }
    public int getTotalRows() { return totalRows; }
    public int getErrorRows() { return errorRows; }
    public String getRowsJson() { return rowsJson; }
    public String getErrorsJson() { return errorsJson; }
    public Instant getCommittedAt() { return committedAt; }
}
