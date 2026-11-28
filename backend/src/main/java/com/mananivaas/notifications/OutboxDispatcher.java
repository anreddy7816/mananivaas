package com.mananivaas.notifications;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.AppProperties;
import com.mananivaas.common.ClockConfig;
import com.mananivaas.receipts.pdf.ReceiptPdfRenderer;

/**
 * Delivers outbox events (at least once) with exponential backoff; after {@link #MAX_ATTEMPTS} the
 * event is DEAD and visible in the table. Rows are claimed with {@code FOR UPDATE SKIP LOCKED}, so
 * several instances can run it. Recipients are resolved at delivery time; nothing is logged but ids.
 */
@Component
public class OutboxDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OutboxDispatcher.class);
    static final int MAX_ATTEMPTS = 8;

    private final JdbcTemplate jdbc;
    private final NotificationGateway gateway;
    private final AppProperties props;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;

    public OutboxDispatcher(JdbcTemplate jdbc, NotificationGateway gateway, AppProperties props, ObjectMapper json,
                            PlatformTransactionManager txManager, Clock clock) {
        this.jdbc = jdbc;
        this.gateway = gateway;
        this.props = props;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /** @return number of events handled in this run */
    public int dispatch() {
        Integer n = tx.execute(s -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT id, apartment_id, type, payload::text AS payload, attempts FROM outbox_events
                    WHERE status = 'PENDING' AND retry_at <= ? ORDER BY retry_at LIMIT 20 FOR UPDATE SKIP LOCKED
                    """, Timestamp.from(clock.instant()));
            for (Map<String, Object> row : rows) {
                UUID id = (UUID) row.get("id");
                int attempts = ((Number) row.get("attempts")).intValue() + 1;
                try {
                    String result = deliver((UUID) row.get("apartment_id"), (String) row.get("type"), row.get("payload").toString());
                    jdbc.update("UPDATE outbox_events SET status = 'DONE', attempts = ?, last_error = ? WHERE id = ?", attempts, result, id);
                } catch (RuntimeException e) {
                    String status = attempts >= MAX_ATTEMPTS ? "DEAD" : "PENDING";
                    Duration backoff = Duration.ofSeconds(30L << Math.min(attempts - 1, 10));
                    jdbc.update("UPDATE outbox_events SET status = ?, attempts = ?, last_error = ?, retry_at = ? WHERE id = ?",
                            status, attempts, e.getClass().getSimpleName(), Timestamp.from(clock.instant().plus(backoff)), id);
                    log.warn("Outbox event {} delivery failed (attempt {}): {}", id, attempts, e.getClass().getSimpleName());
                }
            }
            return rows.size();
        });
        return n == null ? 0 : n;
    }

    /** @return null on success, or a short note when there is nothing to send */
    private String deliver(UUID apartmentId, String type, String payload) {
        if (!OutboxService.RECEIPT_ISSUED.equals(type)) {
            return "UNKNOWN_TYPE";
        }
        UUID receiptId;
        try {
            receiptId = UUID.fromString(json.readTree(payload).path("receiptId").asText());
        } catch (Exception e) {
            return "BAD_PAYLOAD";
        }
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT r.receipt_no, p.amount, a.name AS apartment_name, u.email, u.locale,
                       COALESCE(b.code || '-', '') || f.flat_code AS flat
                FROM receipts r
                JOIN payments p ON p.apartment_id = r.apartment_id AND p.id = r.payment_id
                JOIN apartments a ON a.id = r.apartment_id
                JOIN flats f ON f.apartment_id = p.apartment_id AND f.id = p.flat_id
                LEFT JOIN blocks b ON b.apartment_id = f.apartment_id AND b.id = f.block_id
                JOIN flat_members fm ON fm.apartment_id = p.apartment_id AND fm.flat_id = p.flat_id AND fm.billing_responsible
                     AND fm.start_date <= ? AND (fm.end_date IS NULL OR fm.end_date >= ?)
                JOIN memberships m ON m.apartment_id = fm.apartment_id AND m.id = fm.membership_id AND m.status = 'ACTIVE'
                JOIN users u ON u.id = m.user_id AND u.status = 'ACTIVE' AND u.email IS NOT NULL
                WHERE r.apartment_id = ? AND r.id = ?
                LIMIT 1
                """, today, today, apartmentId, receiptId);
        if (rows.isEmpty()) {
            return "NO_EMAIL_RECIPIENT";
        }
        Map<String, Object> r = rows.get(0);
        String link = props.web().publicBaseUrl() + "/resident/payments";
        boolean sent = gateway.send(new OutboundMessage((String) r.get("email"), OutboundMessage.TemplateKey.RECEIPT_ISSUED,
                (String) r.get("locale"), Map.of("apartmentName", (String) r.get("apartment_name"), "receiptNo", (String) r.get("receipt_no"),
                "amount", ReceiptPdfRenderer.inr((BigDecimal) r.get("amount")), "flat", (String) r.get("flat"), "link", link)));
        if (!sent) {
            throw new IllegalStateException("Transport refused message");
        }
        return null;
    }
}
