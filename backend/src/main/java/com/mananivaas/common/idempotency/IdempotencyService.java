package com.mananivaas.common.idempotency;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.CurrentUser;
import com.mananivaas.common.util.Tokens;

/**
 * Idempotency-Key handling (spec §6). Runs inside the caller's transaction:
 * <ol>
 *   <li>Insert the key row ({@code ON CONFLICT DO NOTHING}). A concurrent request with the same key
 *       blocks here until the first commits, then sees the stored response.</li>
 *   <li>Same key + same request hash returns the stored response; a different hash is a 409.</li>
 *   <li>If the action fails the transaction rolls back and the key is free to retry.</li>
 * </ol>
 */
@Service
public class IdempotencyService {
    private static final Pattern KEY = Pattern.compile("^[A-Za-z0-9_-]{8,100}$");

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public IdempotencyService(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public static String requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw ApiException.badRequest("IDEMPOTENCY_KEY_REQUIRED", "The Idempotency-Key header is required");
        }
        if (!KEY.matcher(key).matches()) {
            throw ApiException.badRequest("IDEMPOTENCY_KEY_INVALID", "Idempotency-Key must be 8-100 characters [A-Za-z0-9_-]");
        }
        return key;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T execute(UUID apartmentId, String scope, String key, Object request, Class<T> type, Supplier<T> action) {
        requireKey(key);
        String hash = hash(request);
        int inserted = jdbc.update("""
                INSERT INTO idempotency_keys (apartment_id, scope, idem_key, request_hash, created_by)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING
                """, apartmentId, scope, key, hash, CurrentUser.idOrNull());
        if (inserted == 0) {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT request_hash, response_body::text AS body FROM idempotency_keys WHERE apartment_id = ? AND scope = ? AND idem_key = ?",
                    apartmentId, scope, key);
            if (rows.isEmpty()) {
                throw ApiException.conflict("IDEMPOTENCY_IN_PROGRESS", "A request with this Idempotency-Key is still being processed");
            }
            if (!hash.equals(rows.get(0).get("request_hash"))) {
                throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED", "This Idempotency-Key was already used for a different request");
            }
            Object body = rows.get(0).get("body");
            if (body == null) {
                throw ApiException.conflict("IDEMPOTENCY_IN_PROGRESS", "A request with this Idempotency-Key is still being processed");
            }
            try {
                return json.readValue(body.toString(), type);
            } catch (Exception e) {
                throw new IllegalStateException("Stored idempotent response unreadable", e);
            }
        }
        T result = action.get();
        try {
            jdbc.update("""
                    UPDATE idempotency_keys SET response_status = ?, response_body = CAST(? AS jsonb)
                    WHERE apartment_id = ? AND scope = ? AND idem_key = ?
                    """, HttpStatus.OK.value(), json.writeValueAsString(result), apartmentId, scope, key);
        } catch (Exception e) {
            throw new IllegalStateException("Could not store idempotent response", e);
        }
        return result;
    }

    private String hash(Object request) {
        try {
            return Tokens.sha256(json.writeValueAsString(request));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
