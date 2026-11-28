package com.mananivaas.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.AppProperties;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deduplicated notification delivery log (spec §2 "delivery log and deduplication"). Queuing the same
 * {@code dedupeKey} twice is a no-op; recipients' addresses and the reminder opt-out are checked again
 * at send time; failures back off and end as DEAD. Payloads carry ids and figures, never addresses.
 */
@Service
public class NotificationJobs {
    private static final Logger log = LoggerFactory.getLogger(NotificationJobs.class);
    static final int MAX_ATTEMPTS = 6;

    public enum Template { DUES_REMINDER, NOTICE_PUBLISHED }

    public record JobView(UUID id, String template, String status, String recipientName, String flatLabel, int attempts,
                          String lastError, Instant createdAt, Instant sentAt) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final NotificationGateway gateway;
    private final AppProperties props;
    private final TenantAccess access;
    private final TransactionTemplate tx;
    private final Clock clock;

    public NotificationJobs(JdbcTemplate jdbc, ObjectMapper json, NotificationGateway gateway, AppProperties props, TenantAccess access,
                            PlatformTransactionManager txManager, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.gateway = gateway;
        this.props = props;
        this.access = access;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /**
     * @param status PENDING normally; SKIPPED to record a decision not to send (e.g. opted out)
     * @return true if a new job was recorded (false: an identical one already exists)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean enqueue(UUID apartmentId, UUID recipientUserId, UUID flatId, Template template, String locale, String dedupeKey,
                           Map<String, String> payload, String status, String note, Instant sendAfter, UUID createdBy) {
        try {
            return jdbc.update("""
                    INSERT INTO notification_jobs (id, apartment_id, recipient_user_id, flat_id, channel, template_key, locale, dedupe_key,
                                                   payload, status, last_error, retry_at, created_by)
                    VALUES (?, ?, ?, ?, 'EMAIL', ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?)
                    ON CONFLICT (apartment_id, dedupe_key) DO NOTHING
                    """, UUID.randomUUID(), apartmentId, recipientUserId, flatId, template.name(), locale, dedupeKey,
                    json.writeValueAsString(payload), status, note, Timestamp.from(sendAfter == null ? clock.instant() : sendAfter),
                    createdBy) == 1;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Transactional(readOnly = true)
    public List<JobView> list(UUID apartmentId, Integer limit) {
        access.require(apartmentId, Permission.NOTIFICATION_LOG_READ);
        int n = limit == null ? 50 : Math.max(1, Math.min(limit, 200));
        return jdbc.query("""
                SELECT j.id, j.template_key, j.status, u.full_name, j.attempts, j.last_error, j.created_at, j.sent_at,
                       CASE WHEN f.id IS NULL THEN NULL WHEN b.code IS NULL THEN f.flat_code ELSE b.code || '-' || f.flat_code END AS flat
                FROM notification_jobs j
                JOIN users u ON u.id = j.recipient_user_id
                LEFT JOIN flats f ON f.apartment_id = j.apartment_id AND f.id = j.flat_id
                LEFT JOIN blocks b ON b.apartment_id = f.apartment_id AND b.id = f.block_id
                WHERE j.apartment_id = ? ORDER BY j.created_at DESC LIMIT ?
                """, (rs, i) -> new JobView(rs.getObject("id", UUID.class), rs.getString("template_key"), rs.getString("status"),
                rs.getString("full_name"), rs.getString("flat"), rs.getInt("attempts"), rs.getString("last_error"),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("sent_at") == null ? null : rs.getTimestamp("sent_at").toInstant()),
                apartmentId, n);
    }

    /** Sends due jobs (claimed with SKIP LOCKED, safe on several instances). @return jobs handled */
    public int dispatch() {
        Integer n = tx.execute(s -> {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    SELECT j.id, j.apartment_id, j.template_key, j.payload::text AS payload, j.attempts,
                           u.email, u.locale, u.status AS user_status, u.reminders_opt_out, a.name AS apartment_name
                    FROM notification_jobs j
                    JOIN users u ON u.id = j.recipient_user_id
                    JOIN apartments a ON a.id = j.apartment_id
                    WHERE j.status IN ('PENDING', 'FAILED') AND j.retry_at <= ?
                    ORDER BY j.retry_at LIMIT 50 FOR UPDATE OF j SKIP LOCKED
                    """, Timestamp.from(clock.instant()));
            for (Map<String, Object> r : rows) {
                handle(r);
            }
            return rows.size();
        });
        return n == null ? 0 : n;
    }

    private void handle(Map<String, Object> r) {
        UUID id = (UUID) r.get("id");
        int attempts = ((Number) r.get("attempts")).intValue() + 1;
        String template = (String) r.get("template_key");
        String email = (String) r.get("email");
        if (email == null || !"ACTIVE".equals(r.get("user_status"))) {
            mark(id, "SKIPPED", attempts, "NO_EMAIL_RECIPIENT", true);
            return;
        }
        if (Template.DUES_REMINDER.name().equals(template) && Boolean.TRUE.equals(r.get("reminders_opt_out"))) {
            mark(id, "SKIPPED", attempts, "OPTED_OUT", true);
            return;
        }
        try {
            String locale = (String) r.get("locale");
            JsonNode p = json.readTree(r.get("payload").toString());
            Map<String, String> params;
            OutboundMessage.TemplateKey key;
            String link = props.web().publicBaseUrl();
            if (Template.DUES_REMINDER.name().equals(template)) {
                key = OutboundMessage.TemplateKey.DUES_REMINDER;
                params = Map.of("apartmentName", (String) r.get("apartment_name"), "flat", p.path("flat").asText(),
                        "amount", p.path("amount").asText(), "dueDate", p.path("dueDate").asText(), "link", link + "/");
            } else {
                key = OutboundMessage.TemplateKey.NOTICE_PUBLISHED;
                boolean te = "te-IN".equals(locale) && p.hasNonNull("titleTe");
                params = Map.of("apartmentName", (String) r.get("apartment_name"),
                        "title", te ? p.path("titleTe").asText() : p.path("titleEn").asText(),
                        "body", te ? p.path("bodyTe").asText() : p.path("bodyEn").asText(), "link", link + "/");
            }
            if (!gateway.send(new OutboundMessage(email, key, locale, params))) {
                throw new IllegalStateException("transport refused");
            }
            mark(id, "SENT", attempts, null, true);
        } catch (Exception e) {
            boolean dead = attempts >= MAX_ATTEMPTS;
            mark(id, dead ? "DEAD" : "FAILED", attempts, e.getClass().getSimpleName(), false);
            log.warn("Notification {} failed (attempt {}): {}", id, attempts, e.getClass().getSimpleName());
        }
    }

    private void mark(UUID id, String status, int attempts, String note, boolean finished) {
        Duration backoff = Duration.ofMinutes(1L << Math.min(attempts - 1, 8));
        jdbc.update("""
                UPDATE notification_jobs SET status = ?, attempts = ?, last_error = ?, sent_at = CASE WHEN ? = 'SENT' THEN ? ELSE sent_at END,
                       retry_at = ? WHERE id = ?
                """, status, attempts, note, status, Timestamp.from(clock.instant()),
                Timestamp.from(finished ? clock.instant() : clock.instant().plus(backoff)), id);
    }

}
