package com.mananivaas.payments.webhook;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.util.Tokens;
import com.mananivaas.payments.GatewayAccount;
import com.mananivaas.payments.GatewayAccountRepository;
import com.mananivaas.payments.OnlinePaymentService;
import com.mananivaas.payments.SettlementService;
import com.mananivaas.payments.provider.PaymentProperties;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.provider.PaymentProvider.ProviderEvent;
import com.mananivaas.payments.provider.PaymentProviders;

/**
 * Durable, idempotent provider event handling (spec §7):
 * <ol>
 *   <li>verify the raw-body signature and replay window — failures are rejected and never stored;</li>
 *   <li>store the normalized event once per (provider, event id) with its tenant resolved only via the
 *       trusted {@code gateway_accounts} mapping; duplicates stop here;</li>
 *   <li>process it in its own transaction, claimed with {@code FOR UPDATE SKIP LOCKED} so concurrent
 *       deliveries and the retry job never process the same event twice;</li>
 *   <li>retryable failures back off exponentially and are dead-lettered after the configured attempts;
 *       mismatches (amount, merchant, unknown order) go to NEEDS_REVIEW with no money effect.</li>
 * </ol>
 * Stored payloads contain only the normalized fields we use (no payer PII).
 */
@Service
public class WebhookService {
    private static final Logger log = LoggerFactory.getLogger(WebhookService.class);

    public enum Source { WEBHOOK, RECONCILIATION }

    public record ReceiveResult(String status, UUID eventId) {
    }

    private final PaymentProviders providers;
    private final GatewayAccountRepository gateways;
    private final OnlinePaymentService online;
    private final SettlementService settlements;
    private final PaymentProperties props;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;

    public WebhookService(PaymentProviders providers, GatewayAccountRepository gateways, OnlinePaymentService online,
                          SettlementService settlements, PaymentProperties props, JdbcTemplate jdbc, ObjectMapper json,
                          PlatformTransactionManager txManager, Clock clock) {
        this.providers = providers;
        this.gateways = gateways;
        this.online = online;
        this.settlements = settlements;
        this.props = props;
        this.jdbc = jdbc;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        // Always a fresh transaction, also when called from an after-commit callback.
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** Entry point for {@code POST /api/v1/webhooks/payments/{provider}}. */
    public ReceiveResult receive(String providerCode, byte[] rawBody, Map<String, String> headers) {
        PaymentProvider provider = providers.find(providerCode).orElseThrow(() -> ApiException.notFound("PROVIDER_NOT_FOUND"));
        ProviderEvent ev;
        try {
            ev = provider.verifyWebhook(rawBody, headers);
        } catch (com.mananivaas.payments.provider.WebhookVerificationException e) {
            log.warn("Rejected {} webhook: {}", provider.code(), e.code());
            throw new ApiException(HttpStatus.UNAUTHORIZED, e.code(), "Webhook verification failed");
        }
        Optional<UUID> stored = store(provider.code(), ev, Tokens.sha256(rawBody), Source.WEBHOOK);
        if (stored.isEmpty()) {
            return new ReceiveResult("DUPLICATE", null);
        }
        process(stored.get());
        return new ReceiveResult("ACCEPTED", stored.get());
    }

    /**
     * Stores an event; empty if this (provider, event id) was already stored. Used by webhooks and by
     * the order reconciliation job (synthetic events built from a server-side fetch).
     */
    public Optional<UUID> store(String providerCode, ProviderEvent ev, String payloadHash, Source source) {
        Optional<GatewayAccount> ga = ev.merchantRef() == null ? Optional.empty() : gateways.resolveMerchant(providerCode, ev.merchantRef());
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("type", ev.type());
        payload.put("merchantRef", ev.merchantRef());
        payload.put("occurredAt", ev.occurredAt().toString());
        payload.put("data", ev.data());
        String body;
        try {
            body = json.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        UUID id = UUID.randomUUID();
        String status = ga.isPresent() ? "RECEIVED" : "NEEDS_REVIEW";
        String error = ga.isPresent() ? null : "UNKNOWN_MERCHANT";
        Integer inserted = tx.execute(s -> jdbc.update("""
                INSERT INTO webhook_events (id, provider, external_event_id, event_type, merchant_ref, apartment_id, payload,
                                            payload_hash, source, status, last_error, received_at)
                VALUES (?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?, ?, ?, ?)
                ON CONFLICT (provider, external_event_id) DO NOTHING
                """, id, providerCode, ev.externalEventId(), truncate(ev.type(), 60), truncate(ev.merchantRef(), 100),
                ga.map(GatewayAccount::getApartmentId).orElse(null), body, payloadHash, source.name(), status, error,
                Timestamp.from(clock.instant())));
        if (inserted == null || inserted == 0) {
            return Optional.empty();
        }
        if (ga.isEmpty()) {
            log.warn("{} event {} for unknown merchant stored for review", providerCode, id);
        }
        return Optional.of(id);
    }

    /** Processes one stored event if it is due and not being processed elsewhere. */
    public void process(UUID eventId) {
        try {
            tx.executeWithoutResult(s -> {
                List<Map<String, Object>> rows = jdbc.queryForList("""
                        SELECT provider, apartment_id, payload::text AS payload FROM webhook_events
                        WHERE id = ? AND status IN ('RECEIVED', 'RETRY') FOR UPDATE SKIP LOCKED
                        """, eventId);
                if (rows.isEmpty()) {
                    return;
                }
                Map<String, Object> row = rows.get(0);
                String providerCode = (String) row.get("provider");
                UUID apartmentId = (UUID) row.get("apartment_id");
                ProviderEvent ev = parse(eventId, row.get("payload").toString());
                PaymentProvider provider = providers.require(providerCode);
                GatewayAccount ga = gateways.resolveMerchant(providerCode, ev.merchantRef())
                        .filter(g -> g.getApartmentId().equals(apartmentId))
                        .orElseThrow(() -> new EventOutcome.NeedsReview("UNKNOWN_MERCHANT"));
                EventOutcome outcome = dispatch(ga, provider, ev);
                finish(eventId, outcome.status().name(), outcome.note());
            });
        } catch (EventOutcome.NeedsReview e) {
            fail(eventId, e.getMessage(), true);
        } catch (RuntimeException e) {
            String code = e instanceof EventOutcome.RetryLater ? e.getMessage()
                    : e instanceof ApiException api ? api.code() : e.getClass().getSimpleName();
            log.warn("Payment event {} failed: {}", eventId, code);
            fail(eventId, code, false);
        }
    }

    private EventOutcome dispatch(GatewayAccount ga, PaymentProvider provider, ProviderEvent ev) {
        return switch (ev.type()) {
            case ProviderEvent.PAYMENT_CAPTURED -> online.captured(ga, provider, ev);
            case ProviderEvent.PAYMENT_FAILED -> online.failed(ga, ev);
            case ProviderEvent.REFUND_PROCESSED -> online.refundProcessed(ga, ev);
            case ProviderEvent.REFUND_FAILED -> online.refundFailed(ga, ev);
            case ProviderEvent.CHARGEBACK -> online.chargeback(ga, ev);
            case ProviderEvent.SETTLEMENT_PROCESSED -> settlements.onSettlementEvent(ga, provider, ev);
            default -> EventOutcome.ignored("UNSUPPORTED_EVENT_TYPE");
        };
    }

    private void finish(UUID eventId, String status, String note) {
        jdbc.update("""
                UPDATE webhook_events SET status = ?, attempts = attempts + 1, processed_at = ?, last_error = ?
                WHERE id = ?
                """, status, Timestamp.from(clock.instant()), status.equals("PROCESSED") ? null : truncate(note, 500), eventId);
    }

    private void fail(UUID eventId, String code, boolean review) {
        tx.executeWithoutResult(s -> {
            List<Integer> attempts = jdbc.queryForList(
                    "SELECT attempts FROM webhook_events WHERE id = ? AND status IN ('RECEIVED', 'RETRY') FOR UPDATE", Integer.class, eventId);
            if (attempts.isEmpty()) {
                return;
            }
            int n = attempts.get(0) + 1;
            String status = review ? "NEEDS_REVIEW" : n >= props.maxEventAttempts() ? "DEAD" : "RETRY";
            Duration backoff = props.retryBase().multipliedBy(1L << Math.min(n - 1, 16));
            if (backoff.compareTo(Duration.ofHours(1)) > 0) {
                backoff = Duration.ofHours(1);
            }
            jdbc.update("UPDATE webhook_events SET status = ?, attempts = ?, last_error = ?, next_attempt_at = ? WHERE id = ?",
                    status, n, truncate(code, 500), Timestamp.from(clock.instant().plus(backoff)), eventId);
        });
    }

    /** Due events for the retry job, oldest first (claiming happens in {@link #process}). */
    public List<UUID> dueEvents(int limit) {
        return jdbc.queryForList("""
                SELECT id FROM webhook_events WHERE status IN ('RECEIVED', 'RETRY') AND next_attempt_at <= ?
                ORDER BY next_attempt_at LIMIT ?
                """, UUID.class, Timestamp.from(clock.instant()), limit);
    }

    private ProviderEvent parse(UUID eventId, String payload) {
        try {
            var root = json.readTree(payload);
            Map<String, String> data = new LinkedHashMap<>();
            root.path("data").fields().forEachRemaining(e -> data.put(e.getKey(), e.getValue().asText()));
            return new ProviderEvent(eventId.toString(), root.path("type").asText(), root.path("merchantRef").asText(null),
                    Instant.parse(root.path("occurredAt").asText()), Map.copyOf(data));
        } catch (Exception e) {
            throw new EventOutcome.NeedsReview("STORED_PAYLOAD_UNREADABLE");
        }
    }

    private static String truncate(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max) : s;
    }
}
