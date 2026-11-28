package com.mananivaas.notifications;

import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Transactional outbox (spec §4/§7): the event row commits with the business change and is delivered
 * later by {@link OutboxDispatcher} with retry/backoff and dead-letter status. Payloads carry ids
 * only, never PII or secrets; recipients are resolved at delivery time.
 */
@Service
public class OutboxService {
    public static final String RECEIPT_ISSUED = "RECEIPT_ISSUED";

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public OutboxService(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(UUID apartmentId, String type, Map<String, String> payload) {
        try {
            jdbc.update("INSERT INTO outbox_events (id, apartment_id, type, payload) VALUES (?, ?, ?, CAST(? AS jsonb))",
                    UUID.randomUUID(), apartmentId, type, json.writeValueAsString(payload));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
