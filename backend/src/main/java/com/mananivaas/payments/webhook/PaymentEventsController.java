package com.mananivaas.payments.webhook;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.audit.AuditService;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Provider event review for treasurers/admins: what arrived, what failed, and manual retry of dead letters. */
@Tag(name = "Payment events")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/payment-events")
public class PaymentEventsController {
    private static final Set<String> STATUSES = Set.of("RECEIVED", "PROCESSED", "IGNORED", "RETRY", "NEEDS_REVIEW", "DEAD");

    public record EventView(UUID id, String provider, String externalEventId, String eventType, String source, String status,
                            int attempts, String lastError, Instant receivedAt, Instant processedAt) {
    }

    private final TenantAccess access;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final WebhookService webhooks;

    private final org.springframework.transaction.support.TransactionTemplate tx;

    public PaymentEventsController(TenantAccess access, JdbcTemplate jdbc, AuditService audit, WebhookService webhooks,
                                   org.springframework.transaction.PlatformTransactionManager txManager) {
        this.tx = new org.springframework.transaction.support.TransactionTemplate(txManager);
        this.access = access;
        this.jdbc = jdbc;
        this.audit = audit;
        this.webhooks = webhooks;
    }

    @Operation(summary = "List provider events",
            description = "Newest first. `status`: `RECEIVED`, `PROCESSED`, `IGNORED`, `RETRY`, `NEEDS_REVIEW` or `DEAD`. "
                    + "`limit`: default 50, clamped to 1-100.")
    @ApiPermission(Permission.RECONCILE)
    @GetMapping
    @Transactional(readOnly = true)
    public List<EventView> list(@PathVariable UUID apartmentId, @RequestParam(required = false) String status,
                                @RequestParam(required = false) Integer limit) {
        access.require(apartmentId, Permission.RECONCILE);
        if (status != null && !STATUSES.contains(status)) {
            throw ApiException.badRequest("INVALID_STATUS", "Unknown status");
        }
        int n = limit == null ? 50 : Math.max(1, Math.min(limit, 100));
        return jdbc.query("""
                SELECT id, provider, external_event_id, event_type, source, status, attempts, last_error, received_at, processed_at
                FROM webhook_events WHERE apartment_id = ? AND (CAST(? AS varchar) IS NULL OR status = ?)
                ORDER BY received_at DESC LIMIT ?
                """, (rs, i) -> new EventView(rs.getObject("id", UUID.class), rs.getString("provider"), rs.getString("external_event_id"),
                rs.getString("event_type"), rs.getString("source"), rs.getString("status"), rs.getInt("attempts"),
                rs.getString("last_error"), rs.getTimestamp("received_at").toInstant(),
                rs.getTimestamp("processed_at") == null ? null : rs.getTimestamp("processed_at").toInstant()),
                apartmentId, status, status, n);
    }

    /** Puts a dead-lettered or reviewed event back in the queue (e.g. after fixing a mapping). */
    @Operation(summary = "Retry a provider event",
            description = "For events in `DEAD` or `NEEDS_REVIEW`.")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/{eventId}/retry")
    public Map<String, String> retry(@PathVariable UUID apartmentId, @PathVariable UUID eventId) {
        access.require(apartmentId, Permission.RECONCILE);
        Integer updated = tx.execute(s -> requeue(apartmentId, eventId));
        if (updated == null || updated == 0) {
            throw ApiException.notFound("PAYMENT_EVENT_NOT_FOUND");
        }
        webhooks.process(eventId);
        return Map.of("status", "REQUEUED");
    }

    private Integer requeue(UUID apartmentId, UUID eventId) {
        int n = jdbc.update("""
                UPDATE webhook_events SET status = 'RETRY', attempts = 0, next_attempt_at = now()
                WHERE id = ? AND apartment_id = ? AND status IN ('DEAD', 'NEEDS_REVIEW')
                """, eventId, apartmentId);
        if (n > 0) {
            audit.record(apartmentId, "PAYMENT_EVENT_REQUEUED", "WEBHOOK_EVENT", eventId, Map.of());
        }
        return n;
    }
}
