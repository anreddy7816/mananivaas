package com.mananivaas.statements;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
 * One locked version of a month-end statement. The snapshot never changes; reopening keeps this row
 * (status REOPENED) so prior versions are preserved and a new version can be locked (spec §2).
 */
@Entity
@Table(name = "monthly_statements")
public class MonthlyStatement extends TenantEntity {

    public enum Status { LOCKED, PUBLISHED, REOPENED }

    @Column(name = "period", nullable = false, updatable = false)
    private LocalDate period;

    @Column(name = "version", nullable = false, updatable = false)
    private int statementVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private Status status = Status.LOCKED;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "snapshot_json", nullable = false, updatable = false)
    private String snapshotJson;

    @Column(name = "closing_total", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal closingTotal;

    @Column(name = "locked_by", nullable = false, updatable = false)
    private UUID lockedBy;

    @Column(name = "locked_at", nullable = false, updatable = false)
    private Instant lockedAt;

    @Column(name = "published_by")
    private UUID publishedBy;

    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "reopened_by")
    private UUID reopenedBy;

    @Column(name = "reopened_at")
    private Instant reopenedAt;

    @Column(name = "reopen_reason")
    private String reopenReason;

    @Version
    @Column(name = "row_version", nullable = false)
    private Long rowVersion;

    protected MonthlyStatement() {
    }

    public MonthlyStatement(UUID apartmentId, LocalDate period, int statementVersion, String snapshotJson, BigDecimal closingTotal,
                            UUID lockedBy, Instant lockedAt) {
        super(apartmentId, lockedBy);
        this.period = period;
        this.statementVersion = statementVersion;
        this.snapshotJson = snapshotJson;
        this.closingTotal = closingTotal;
        this.lockedBy = lockedBy;
        this.lockedAt = lockedAt;
    }

    public void publish(UUID by, Instant at) {
        this.status = Status.PUBLISHED;
        this.publishedBy = by;
        this.publishedAt = at;
    }

    public void reopen(UUID by, Instant at, String reason) {
        this.status = Status.REOPENED;
        this.reopenedBy = by;
        this.reopenedAt = at;
        this.reopenReason = reason;
    }

    public LocalDate getPeriod() { return period; }
    public int getStatementVersion() { return statementVersion; }
    public Status getStatus() { return status; }
    public String getSnapshotJson() { return snapshotJson; }
    public BigDecimal getClosingTotal() { return closingTotal; }
    public UUID getLockedBy() { return lockedBy; }
    public Instant getLockedAt() { return lockedAt; }
    public UUID getPublishedBy() { return publishedBy; }
    public Instant getPublishedAt() { return publishedAt; }
    public Instant getReopenedAt() { return reopenedAt; }
    public String getReopenReason() { return reopenReason; }
}
