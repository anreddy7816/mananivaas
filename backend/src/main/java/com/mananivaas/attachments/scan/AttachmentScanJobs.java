package com.mananivaas.attachments.scan;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.mananivaas.audit.AuditService;

/**
 * Scans uploads waiting in NOT_SCANNED (ADR-0013). Rows are claimed with SKIP LOCKED and a lease, the scanner is called
 * outside any database transaction, and the verdict is recorded in its own transaction: CLEAN, INFECTED (content
 * deleted, audited) or, after repeated scanner errors with backoff, SCAN_FAILED (audited, for staff review).
 */
@Component
public class AttachmentScanJobs {
    private static final Logger log = LoggerFactory.getLogger(AttachmentScanJobs.class);
    private static final int BATCH = 20;

    private final MalwareScanner scanner;
    private final ScanProperties props;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final AuditService audit;
    private final Clock clock;

    public AttachmentScanJobs(MalwareScanner scanner, ScanProperties props, JdbcTemplate jdbc,
                              org.springframework.transaction.PlatformTransactionManager txManager, AuditService audit, Clock clock) {
        this.scanner = scanner;
        this.props = props;
        this.jdbc = jdbc;
        // Always a fresh transaction: scanNow runs from an after-commit callback, where REQUIRED would join the
        // already-committed upload transaction.
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.audit = audit;
        this.clock = clock;
    }

    private record Claimed(UUID id, UUID apartmentId, UUID ownerId, String ownerType, int attempts) {
    }

    private Duration lease() {
        return props.timeout().multipliedBy(2).plusMinutes(1);
    }

    /** Scans due files. @return files handled */
    public int scanDue() {
        if (!props.enabled()) {
            return 0;
        }
        List<Claimed> claimed = claim("", List.of());
        claimed.forEach(this::process);
        return claimed.size();
    }

    /** Immediate scan right after an upload commits; on any problem the file is left for {@link #scanDue}. */
    public void scanNow(UUID apartmentId, UUID attachmentId) {
        if (!props.enabled()) {
            return;
        }
        try {
            claim(" AND apartment_id = ? AND id = ?", List.of(apartmentId, attachmentId)).forEach(this::process);
        } catch (RuntimeException e) {
            log.warn("Immediate attachment scan deferred: {}", e.getClass().getSimpleName());
        }
    }

    private List<Claimed> claim(String filter, List<Object> args) {
        List<Claimed> out = tx.execute(s -> {
            Instant now = clock.instant();
            Object[] params = new Object[args.size() + 1];
            params[0] = Timestamp.from(now);
            for (int i = 0; i < args.size(); i++) {
                params[i + 1] = args.get(i);
            }
            String sql = "SELECT id, apartment_id, owner_id, owner_type, scan_attempts FROM attachments"
                    + " WHERE scan_status = 'NOT_SCANNED' AND (next_scan_at IS NULL OR next_scan_at <= ?)" + filter
                    + " ORDER BY next_scan_at NULLS FIRST, created_at LIMIT " + BATCH + " FOR UPDATE SKIP LOCKED";
            List<Claimed> rows = jdbc.query(sql,
                    (rs, i) -> new Claimed(rs.getObject("id", UUID.class), rs.getObject("apartment_id", UUID.class),
                            rs.getObject("owner_id", UUID.class), rs.getString("owner_type"), rs.getInt("scan_attempts")), params);
            for (Claimed c : rows) {
                jdbc.update("UPDATE attachments SET next_scan_at = ? WHERE apartment_id = ? AND id = ?",
                        Timestamp.from(now.plus(lease())), c.apartmentId(), c.id());
            }
            return rows;
        });
        return out == null ? List.of() : out;
    }

    private void process(Claimed c) {
        List<byte[]> content = jdbc.query("SELECT content FROM attachment_contents WHERE apartment_id = ? AND attachment_id = ?",
                (rs, i) -> rs.getBytes(1), c.apartmentId(), c.id());
        MalwareScanner.Result result = content.isEmpty() ? MalwareScanner.Result.error("CONTENT_MISSING") : scanner.scan(content.get(0));
        tx.executeWithoutResult(s -> record(c, result));
    }

    private void record(Claimed c, MalwareScanner.Result r) {
        Instant now = clock.instant();
        int attempts = c.attempts() + 1;
        switch (r.verdict()) {
            case CLEAN -> jdbc.update("""
                    UPDATE attachments SET scan_status = 'CLEAN', scan_attempts = ?, scanned_at = ?, next_scan_at = NULL,
                           version = version + 1
                    WHERE apartment_id = ? AND id = ? AND scan_status = 'NOT_SCANNED'""",
                    attempts, Timestamp.from(now), c.apartmentId(), c.id());
            case INFECTED -> {
                int n = jdbc.update("""
                        UPDATE attachments SET scan_status = 'INFECTED', scan_attempts = ?, scanned_at = ?, next_scan_at = NULL,
                               scan_signature = ?, version = version + 1
                        WHERE apartment_id = ? AND id = ? AND scan_status = 'NOT_SCANNED'""",
                        attempts, Timestamp.from(now), r.detail(), c.apartmentId(), c.id());
                if (n == 1) {
                    jdbc.update("DELETE FROM attachment_contents WHERE apartment_id = ? AND attachment_id = ?", c.apartmentId(), c.id());
                    audit.recordAs(null, c.apartmentId(), "ATTACHMENT_QUARANTINED", c.ownerType(), c.ownerId(),
                            Map.of("attachment", c.id().toString(), "signature", r.detail()));
                    log.warn("Attachment quarantined: malware signature {}", r.detail());
                }
            }
            case ERROR -> {
                if (attempts >= props.maxAttempts()) {
                    int n = jdbc.update("""
                            UPDATE attachments SET scan_status = 'SCAN_FAILED', scan_attempts = ?, next_scan_at = NULL,
                                   scan_signature = ?, version = version + 1
                            WHERE apartment_id = ? AND id = ? AND scan_status = 'NOT_SCANNED'""",
                            attempts, r.detail(), c.apartmentId(), c.id());
                    if (n == 1) {
                        audit.recordAs(null, c.apartmentId(), "ATTACHMENT_SCAN_FAILED", c.ownerType(), c.ownerId(),
                                Map.of("attachment", c.id().toString(), "reason", r.detail()));
                    }
                } else {
                    long minutes = Math.min(60, 1L << Math.min(attempts - 1, 6)); // 1, 2, 4, ... 60 min
                    jdbc.update("UPDATE attachments SET scan_attempts = ?, next_scan_at = ? WHERE apartment_id = ? AND id = ?",
                            attempts, Timestamp.from(now.plus(Duration.ofMinutes(minutes))), c.apartmentId(), c.id());
                }
            }
        }
    }

    /** Staff retry after SCAN_FAILED (e.g. once the scanner is back). */
    public void requeue(UUID apartmentId, UUID attachmentId) {
        jdbc.update("""
                UPDATE attachments SET scan_status = 'NOT_SCANNED', scan_attempts = 0, next_scan_at = NULL, scan_signature = NULL,
                       version = version + 1
                WHERE apartment_id = ? AND id = ? AND scan_status = 'SCAN_FAILED'""", apartmentId, attachmentId);
    }
}
