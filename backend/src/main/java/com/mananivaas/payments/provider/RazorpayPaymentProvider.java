package com.mananivaas.payments.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Razorpay adapter (sandbox), written only from Razorpay's public API documentation (ADR-0011):
 * <ul>
 *   <li>Orders: {@code POST /orders} (amount in paise, {@code receipt} ≤ 40 chars, unique per account).</li>
 *   <li>Payments: {@code GET /payments/{id}}, {@code GET /orders/{id}/payments}; statuses
 *       created/authorized/captured/refunded/failed.</li>
 *   <li>Refunds: {@code POST /payments/{id}/refund} with header {@code X-Refund-Idempotency}.</li>
 *   <li>Settlements: {@code GET /settlements/{id}} plus {@code GET /settlements/recon/combined}, items grouped
 *       by {@code settlement_id}.</li>
 *   <li>Webhooks: {@code X-Razorpay-Signature} = hex HMAC-SHA256 of the raw body with the account's webhook
 *       secret; {@code x-razorpay-event-id} identifies the event (deduplicated by the event store). There is
 *       no signed timestamp, so the signed {@code created_at} is checked against a replay window.</li>
 *   <li>Checkout return: hex HMAC-SHA256 of {@code order_id + "|" + razorpay_payment_id} with the key secret.</li>
 * </ul>
 * Each society uses its own Razorpay account and credentials (resolved by {@code account_id}); HTTP Basic
 * auth with key id / key secret. Only test-mode keys are accepted unless the owner approved live mode.
 * Payment fields such as payer email/contact are never read, stored or logged.
 */
public class RazorpayPaymentProvider implements PaymentProvider {
    public static final String CODE = "RAZORPAY";
    static final Duration REPLAY_WINDOW = Duration.ofDays(7);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private final RazorpayProperties props;
    private final Map<String, RazorpayProperties.Account> accounts; // case-insensitive by account id
    private final RestClient http;
    private final ObjectMapper json;
    private final Clock clock;

    public RazorpayPaymentProvider(RazorpayProperties props, RestClient.Builder builder, ObjectMapper json, Clock clock) {
        this(props, builder.baseUrl(props.baseUrl()).requestFactory(timeouts(props.timeout())).build(), json, clock);
    }

    /** Tests pass a client bound to a mock server. */
    RazorpayPaymentProvider(RazorpayProperties props, RestClient http, ObjectMapper json, Clock clock) {
        this.props = props;
        this.json = json;
        this.clock = clock;
        Map<String, RazorpayProperties.Account> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (props.accounts() != null) {
            props.accounts().forEach((ref, acc) -> {
                if (acc == null || blank(acc.keyId()) || blank(acc.keySecret()) || blank(acc.webhookSecret())) {
                    throw new IllegalStateException("Razorpay account " + ref + " needs key-id, key-secret and webhook-secret");
                }
                if (!props.liveApproved() && !acc.keyId().startsWith("rzp_test_")) {
                    throw new IllegalStateException("Razorpay account " + ref + " uses a live key; only test-mode keys are allowed "
                            + "until the owner approves live payments (app.payments.razorpay.live-approved)");
                }
                map.put(ref, acc);
            });
        }
        this.accounts = map;
        this.http = http;
    }

    private static SimpleClientHttpRequestFactory timeouts(Duration timeout) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        return factory;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public boolean supportsMerchant(String merchantRef) {
        return merchantRef != null && accounts.containsKey(merchantRef);
    }

    @Override
    public boolean requiresVerification() {
        return true;
    }

    // ------------------------------------------------------------------ orders and payments

    @Override
    public CreatedOrder createOrder(OrderRequest r) {
        RazorpayProperties.Account acc = account(r.merchantRef());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", r.amountPaise());
        body.put("currency", r.currency());
        body.put("receipt", receipt(r.receiptRef()));
        body.put("notes", Map.of("order_ref", r.receiptRef()));
        JsonNode res = call(() -> http.post().uri("/orders").headers(h -> h.setBasicAuth(acc.keyId(), acc.keySecret()))
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class));
        return new CreatedOrder(text(res, "id"), checkoutFields(r.merchantRef(), text(res, "id"), r.amountPaise()));
    }

    @Override
    public Map<String, String> checkoutFields(String merchantRef, String externalOrderId, long amountPaise) {
        RazorpayProperties.Account acc = account(merchantRef);
        Map<String, String> m = new LinkedHashMap<>();
        m.put("provider", CODE);
        m.put("checkoutRef", externalOrderId);
        m.put("keyId", acc.keyId()); // publishable key id, required by Checkout; the key secret never leaves the server
        m.put("amountPaise", Long.toString(amountPaise));
        m.put("currency", "INR");
        m.put("name", props.checkoutName());
        return m;
    }

    @Override
    public boolean verifyCheckoutReturn(String merchantRef, String externalOrderId, String externalPaymentId, String signature) {
        if (!supportsMerchant(merchantRef) || blank(externalOrderId) || blank(externalPaymentId) || blank(signature)) {
            return false;
        }
        String expected = hmacHex(account(merchantRef).keySecret(), (externalOrderId + "|" + externalPaymentId).getBytes(StandardCharsets.UTF_8));
        return constantTimeEquals(expected, signature);
    }

    @Override
    public ProviderPayment fetchPayment(String merchantRef, String externalPaymentId) {
        RazorpayProperties.Account acc = account(merchantRef);
        JsonNode p = callOrNull(() -> http.get().uri("/payments/{id}", externalPaymentId)
                .headers(h -> h.setBasicAuth(acc.keyId(), acc.keySecret())).retrieve().body(JsonNode.class));
        return p == null ? null : toPayment(merchantRef, p);
    }

    @Override
    public ProviderOrder fetchOrder(String merchantRef, String externalOrderId) {
        RazorpayProperties.Account acc = account(merchantRef);
        JsonNode res = callOrNull(() -> http.get().uri("/orders/{id}/payments", externalOrderId)
                .headers(h -> h.setBasicAuth(acc.keyId(), acc.keySecret())).retrieve().body(JsonNode.class));
        if (res == null) {
            return null;
        }
        List<ProviderPayment> list = new ArrayList<>();
        long amount = 0;
        for (JsonNode p : res.path("items")) {
            ProviderPayment pp = toPayment(merchantRef, p);
            list.add(pp);
            amount = pp.amountPaise();
        }
        boolean paid = list.stream().anyMatch(p -> p.state() == PaymentState.CAPTURED);
        // Order expiry is ours (payment_orders.expires_at and the 2-day recheck window), not Razorpay's.
        return new ProviderOrder(externalOrderId, merchantRef, amount, paid ? OrderState.PAID : OrderState.CREATED, List.copyOf(list));
    }

    private ProviderPayment toPayment(String merchantRef, JsonNode p) {
        String status = p.path("status").asText("");
        PaymentState state = switch (status) {
            // A refunded payment was captured first; refunds are tracked as separate events.
            case "captured", "refunded" -> PaymentState.CAPTURED;
            case "failed" -> PaymentState.FAILED;
            default -> PaymentState.CREATED; // created, authorized (awaiting capture)
        };
        return new ProviderPayment(text(p, "id"), p.path("order_id").asText(null), merchantRef, p.path("amount").asLong(),
                p.path("currency").asText(""), state, p.path("method").asText(null));
    }

    // ------------------------------------------------------------------ refunds

    @Override
    public RefundResult refund(String merchantRef, String externalPaymentId, long amountPaise, String idempotencyKey) {
        RazorpayProperties.Account acc = account(merchantRef);
        if (idempotencyKey == null || !idempotencyKey.matches("^[A-Za-z0-9_-]{10,}$")) {
            throw new IllegalArgumentException("Refund idempotency key must be at least 10 characters [A-Za-z0-9_-]");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amountPaise);
        body.put("speed", "normal");
        JsonNode res = call(() -> http.post().uri("/payments/{id}/refund", externalPaymentId)
                .headers(h -> {
                    h.setBasicAuth(acc.keyId(), acc.keySecret());
                    h.set("X-Refund-Idempotency", idempotencyKey);
                })
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(JsonNode.class));
        RefundState state = switch (res.path("status").asText("")) {
            case "processed" -> RefundState.PROCESSED;
            case "failed" -> RefundState.FAILED;
            default -> RefundState.PENDING;
        };
        return new RefundResult(text(res, "id"), state);
    }

    // ------------------------------------------------------------------ settlements

    /**
     * Settlement totals from {@code GET /settlements/{id}}; its captures and refunds from the recon report
     * of the settlement's day (IST), filtered by {@code settlement_id}. Per item, the deduction is
     * {@code amount - credit} for payments (fee and tax, whatever their split) and {@code debit} for refunds.
     * Transfers and adjustments are passed through as their own line kinds, which the settlement service
     * reports as discrepancies for a person to review.
     */
    @Override
    public ProviderSettlement fetchSettlement(String merchantRef, String externalSettlementId) {
        RazorpayProperties.Account acc = account(merchantRef);
        JsonNode s = callOrNull(() -> http.get().uri("/settlements/{id}", externalSettlementId)
                .headers(h -> h.setBasicAuth(acc.keyId(), acc.keySecret())).retrieve().body(JsonNode.class));
        if (s == null || !"processed".equals(s.path("status").asText())) {
            return null; // not (yet) paid out
        }
        LocalDate day = Instant.ofEpochSecond(s.path("created_at").asLong()).atZone(IST).toLocalDate();
        List<SettlementLine> lines = new ArrayList<>();
        long gross = 0;
        long fees = 0;
        long refunds = 0;
        int skip = 0;
        while (true) {
            int offset = skip;
            JsonNode page = call(() -> http.get()
                    .uri(u -> u.path("/settlements/recon/combined").queryParam("year", day.getYear())
                            .queryParam("month", day.getMonthValue()).queryParam("day", day.getDayOfMonth())
                            .queryParam("count", 1000).queryParam("skip", offset).build())
                    .headers(h -> h.setBasicAuth(acc.keyId(), acc.keySecret())).retrieve().body(JsonNode.class));
            JsonNode items = page.path("items");
            for (JsonNode it : items) {
                if (!externalSettlementId.equals(it.path("settlement_id").asText())) {
                    continue;
                }
                String type = it.path("type").asText("");
                switch (type) {
                    case "payment" -> {
                        long amount = it.path("amount").asLong();
                        gross += amount;
                        fees += amount - it.path("credit").asLong();
                        lines.add(new SettlementLine(SettlementLine.PAYMENT, text(it, "entity_id"), amount));
                    }
                    case "refund" -> {
                        long debit = it.path("debit").asLong();
                        refunds += debit;
                        lines.add(new SettlementLine(SettlementLine.REFUND, text(it, "entity_id"), debit));
                    }
                    default -> lines.add(new SettlementLine(type.toUpperCase(Locale.ROOT), it.path("entity_id").asText(""),
                            it.path("amount").asLong()));
                }
            }
            if (items.size() < 1000) {
                break;
            }
            skip += 1000;
        }
        return new ProviderSettlement(externalSettlementId, merchantRef, gross, fees, refunds, s.path("amount").asLong(), day,
                List.copyOf(lines));
    }

    // ------------------------------------------------------------------ webhooks

    @Override
    public ProviderEvent verifyWebhook(byte[] rawBody, Map<String, String> headers) {
        String signature = header(headers, "x-razorpay-signature");
        String eventId = header(headers, "x-razorpay-event-id");
        if (blank(signature) || blank(eventId)) {
            throw new WebhookVerificationException("WEBHOOK_SIGNATURE_MISSING", "Signature or event id header missing");
        }
        JsonNode root;
        try {
            root = json.readTree(rawBody);
        } catch (Exception e) {
            throw new WebhookVerificationException("WEBHOOK_PAYLOAD_INVALID", "Body is not JSON");
        }
        // account_id only selects which secret to verify with; nothing is trusted before verification.
        String accountId = root.path("account_id").asText("");
        RazorpayProperties.Account acc = accounts.get(accountId);
        if (acc == null) {
            throw new WebhookVerificationException("WEBHOOK_UNKNOWN_ACCOUNT", "No configured Razorpay account for this webhook");
        }
        if (!constantTimeEquals(hmacHex(acc.webhookSecret(), rawBody), signature)) {
            throw new WebhookVerificationException("WEBHOOK_SIGNATURE_INVALID", "Signature does not match");
        }
        Instant createdAt = Instant.ofEpochSecond(root.path("created_at").asLong(0));
        if (Duration.between(createdAt, clock.instant()).abs().compareTo(REPLAY_WINDOW) > 0) {
            throw new WebhookVerificationException("WEBHOOK_TIMESTAMP_OUT_OF_RANGE", "Event is outside the replay window");
        }
        String event = root.path("event").asText("");
        JsonNode payload = root.path("payload");
        Map<String, String> data = new LinkedHashMap<>();
        String type;
        switch (event) {
            case "payment.captured", "payment.failed" -> {
                JsonNode p = payload.path("payment").path("entity");
                type = event.equals("payment.captured") ? ProviderEvent.PAYMENT_CAPTURED : ProviderEvent.PAYMENT_FAILED;
                put(data, "orderId", p.path("order_id"));
                put(data, "paymentId", p.path("id"));
                put(data, "amountPaise", p.path("amount"));
                put(data, "currency", p.path("currency"));
                put(data, "method", p.path("method"));
                put(data, "reason", p.path("error_reason"));
            }
            case "refund.processed", "refund.failed" -> {
                JsonNode r = payload.path("refund").path("entity");
                type = event.equals("refund.processed") ? ProviderEvent.REFUND_PROCESSED : ProviderEvent.REFUND_FAILED;
                put(data, "refundId", r.path("id"));
                put(data, "paymentId", r.path("payment_id"));
                put(data, "amountPaise", r.path("amount"));
            }
            case "payment.dispute.lost" -> {
                JsonNode d = payload.path("dispute").path("entity");
                type = ProviderEvent.CHARGEBACK;
                put(data, "paymentId", d.path("payment_id"));
                put(data, "disputeId", d.path("id"));
                put(data, "amountPaise", d.path("amount_deducted"));
                put(data, "reason", d.path("reason_code"));
            }
            case "settlement.processed" -> {
                // The settlement webhook payload is not documented on the pages we verified; use the id only if
                // present. Staff can always import a settlement by id instead (POST /settlements/import).
                type = ProviderEvent.SETTLEMENT_PROCESSED;
                put(data, "settlementId", payload.path("settlement").path("entity").path("id"));
            }
            default -> type = event; // e.g. order.paid, payment.authorized: stored, then ignored as unsupported
        }
        return new ProviderEvent(eventId, type, accountId, createdAt, Map.copyOf(data));
    }

    // ------------------------------------------------------------------ helpers

    private RazorpayProperties.Account account(String merchantRef) {
        RazorpayProperties.Account acc = merchantRef == null ? null : accounts.get(merchantRef);
        if (acc == null) {
            throw new IllegalStateException("No Razorpay credentials configured for this merchant");
        }
        return acc;
    }

    /** Razorpay receipts are ≤ 40 characters and unique per account: our order UUID without dashes (32). */
    static String receipt(String orderRef) {
        String r = orderRef.replace("-", "");
        return r.length() > 40 ? r.substring(0, 40) : r;
    }

    private interface Call {
        JsonNode run();
    }

    private static JsonNode call(Call c) {
        try {
            JsonNode n = c.run();
            if (n == null) {
                throw new ProviderException("EMPTY_RESPONSE", 0);
            }
            return n;
        } catch (RestClientResponseException e) {
            throw new ProviderException(errorCode(e), e.getStatusCode().value());
        } catch (org.springframework.web.client.ResourceAccessException e) {
            throw new ProviderException("PROVIDER_UNREACHABLE", 0);
        }
    }

    /** Like {@link #call} but returns null when Razorpay says the id does not exist (400/404). */
    private static JsonNode callOrNull(Call c) {
        try {
            return c.run();
        } catch (RestClientResponseException e) {
            HttpStatusCode s = e.getStatusCode();
            if (s.value() == 404 || (s.value() == 400 && "BAD_REQUEST_ERROR".equals(errorCode(e)))) {
                return null;
            }
            throw new ProviderException(errorCode(e), s.value());
        } catch (org.springframework.web.client.ResourceAccessException e) {
            throw new ProviderException("PROVIDER_UNREACHABLE", 0);
        }
    }

    private static String errorCode(RestClientResponseException e) {
        try {
            JsonNode n = new ObjectMapper().readTree(e.getResponseBodyAsByteArray());
            String code = n.path("error").path("code").asText("");
            return code.isEmpty() ? "HTTP_" + e.getStatusCode().value() : code;
        } catch (Exception ignored) {
            return "HTTP_" + e.getStatusCode().value();
        }
    }

    /** A provider call failed. Carries only Razorpay's error code and HTTP status (no payload, no PII). */
    public static class ProviderException extends RuntimeException {
        private final int status;

        public ProviderException(String code, int status) {
            super(code);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    static String hmacHex(String secret, byte[] message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(message));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean constantTimeEquals(String expectedHex, String given) {
        return MessageDigest.isEqual(expectedHex.getBytes(StandardCharsets.US_ASCII),
                given.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII));
    }

    private static void put(Map<String, String> data, String key, JsonNode n) {
        if (n != null && !n.isMissingNode() && !n.isNull() && !n.asText().isEmpty()) {
            data.put(key, n.asText());
        }
    }

    private static String text(JsonNode n, String field) {
        String v = n.path(field).asText("");
        if (v.isEmpty()) {
            throw new ProviderException("RESPONSE_MISSING_" + field.toUpperCase(Locale.ROOT), 0);
        }
        return v;
    }

    private static String header(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

}
