package com.mananivaas.audit;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.security.CurrentUser;
import com.mananivaas.common.web.CorrelationIdFilter;

import jakarta.persistence.EntityManager;

/**
 * Append-only audit trail, written in the caller's transaction so the audit row and the change
 * commit or roll back together.
 */
@Service
public class AuditService {
    private static final Set<String> REDACTED_KEY_PARTS = Set.of("password", "token", "secret", "hash", "otp", "account_number");

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final EntityManager entityManager;

    public AuditService(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock, EntityManager entityManager) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.entityManager = entityManager;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID apartmentId, String action, String entityType, UUID entityId, Map<String, ?> changes) {
        recordAs(CurrentUser.idOrNull(), apartmentId, action, entityType, entityId, changes);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAs(UUID actorId, UUID apartmentId, String action, String entityType, UUID entityId, Map<String, ?> changes) {
        // Flush pending JPA inserts first so this JDBC insert's foreign keys (e.g. a just-created
        // apartment) already exist in the transaction.
        entityManager.flush();
        jdbc.update("""
                INSERT INTO audit_events (id, apartment_id, actor_user_id, action, entity_type, entity_id, changes, occurred_at, correlation_id)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)
                """,
                UUID.randomUUID(), apartmentId, actorId, action, entityType, entityId,
                toJson(redact(changes)), Timestamp.from(clock.instant()), CorrelationIdFilter.current());
    }

    static Map<String, Object> redact(Map<String, ?> changes) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (changes == null) {
            return out;
        }
        changes.forEach((k, v) -> {
            String lower = k.toLowerCase(Locale.ROOT);
            boolean secret = REDACTED_KEY_PARTS.stream().anyMatch(lower::contains);
            out.put(k, secret ? "[REDACTED]" : v);
        });
        return out;
    }

    private String toJson(Map<String, Object> value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Audit serialization failed", e);
        }
    }
}
