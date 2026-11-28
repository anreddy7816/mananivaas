package com.mananivaas.payments.provider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mananivaas.common.ClockConfig;

/**
 * In-memory stand-in for a payment gateway, for automated tests and local development only
 * (enabled by {@code app.payments.mock.enabled}). Its webhook format and signature scheme are our own
 * and imitate no real provider: HMAC-SHA256 over {@code "<timestamp>.<raw body>"} in
 * {@code X-Mock-Signature}, epoch seconds in {@code X-Mock-Timestamp}, with a replay window.
 *
 * <p>State lives in memory and is lost on restart; it is never used with real money.
 */
public class MockPaymentProvider implements PaymentProvider {
    public static final String CODE = "MOCK";
    public static final String SIGNATURE_HEADER = "x-mock-signature";
    public static final String TIMESTAMP_HEADER = "x-mock-timestamp";

    /** A webhook ready to be delivered to {@code POST /api/v1/webhooks/payments/mock}. */
    public record SignedWebhook(byte[] body, Map<String, String> headers) {
    }

    private record MockOrder(String id, String merchantRef, String receiptRef, long amountPaise, Instant expiresAt) {
    }

    private record MockPayment(String id, String orderId, String merchantRef, long amountPaise, PaymentState state) {
    }

    private record MockRefund(String id, String paymentId, String merchantRef, long amountPaise, RefundState state) {
    }

    private final byte[] secret;
    private final Duration tolerance;
    private final Clock clock;
    private final ObjectMapper json;

    private final Map<String, MockOrder> orders = new ConcurrentHashMap<>();
    private final Map<String, String> orderByReceipt = new ConcurrentHashMap<>();
    private final Map<String, MockPayment> payments = new ConcurrentHashMap<>();
    private final Map<String, MockRefund> refunds = new ConcurrentHashMap<>();
    private final Map<String, String> refundByIdempotencyKey = new ConcurrentHashMap<>();
    private final Map<String, ProviderSettlement> settlements = new ConcurrentHashMap<>();
    private final Map<String, Boolean> settledIds = new ConcurrentHashMap<>();

    public MockPaymentProvider(String secret, Duration tolerance, Clock clock, ObjectMapper json) {
        if (secret == null || secret.length() < 32) {
            throw new IllegalStateException("app.payments.mock.webhook-secret must be at least 32 characters");
        }
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.tolerance = tolerance;
        this.clock = clock;
        this.json = json;
    }

    @Override
    public String code() {
        return CODE;
    }

    public static String newMerchantRef() {
        return "mock_merchant_" + shortId();
    }

    // ------------------------------------------------------------------ port

    @Override
    public synchronized CreatedOrder createOrder(OrderRequest r) {
        String existing = orderByReceipt.get(r.receiptRef());
        MockOrder order = existing == null ? null : orders.get(existing);
        if (order == null) {
            order = new MockOrder("mock_order_" + shortId(), r.merchantRef(), r.receiptRef(), r.amountPaise(), r.expiresAt());
            orders.put(order.id(), order);
            orderByReceipt.put(r.receiptRef(), order.id());
        }
        return new CreatedOrder(order.id(), Map.of("provider", CODE, "checkoutRef", order.id()));
    }

    @Override
    public ProviderEvent verifyWebhook(byte[] rawBody, Map<String, String> headers) {
        String ts = header(headers, TIMESTAMP_HEADER);
        String sig = header(headers, SIGNATURE_HEADER);
        if (ts == null || sig == null) {
            throw new WebhookVerificationException("WEBHOOK_SIGNATURE_MISSING", "Signature headers are missing");
        }
        long epoch;
        try {
            epoch = Long.parseLong(ts);
        } catch (NumberFormatException e) {
            throw new WebhookVerificationException("WEBHOOK_SIGNATURE_INVALID", "Malformed timestamp");
        }
        byte[] expected = hmac(ts, rawBody).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(expected, sig.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.US_ASCII))) {
            throw new WebhookVerificationException("WEBHOOK_SIGNATURE_INVALID", "Signature does not match");
        }
        Instant sent = Instant.ofEpochSecond(epoch);
        if (Duration.between(sent, clock.instant()).abs().compareTo(tolerance) > 0) {
            throw new WebhookVerificationException("WEBHOOK_TIMESTAMP_OUT_OF_RANGE", "Timestamp outside the replay window");
        }
        try {
            JsonNode root = json.readTree(rawBody);
            Map<String, String> data = new LinkedHashMap<>();
            root.path("data").fields().forEachRemaining(e -> data.put(e.getKey(), e.getValue().asText()));
            String id = text(root, "id");
            String type = text(root, "type");
            String merchant = text(root, "merchantRef");
            Instant createdAt = Instant.parse(text(root, "createdAt"));
            return new ProviderEvent(id, type, merchant, createdAt, Map.copyOf(data));
        } catch (WebhookVerificationException e) {
            throw e;
        } catch (Exception e) {
            throw new WebhookVerificationException("WEBHOOK_PAYLOAD_INVALID", "Event body is not valid");
        }
    }

    @Override
    public ProviderPayment fetchPayment(String merchantRef, String externalPaymentId) {
        MockPayment p = payments.get(externalPaymentId);
        if (p == null || !p.merchantRef().equals(merchantRef)) {
            return null;
        }
        return toProvider(p);
    }

    @Override
    public ProviderOrder fetchOrder(String merchantRef, String externalOrderId) {
        MockOrder o = orders.get(externalOrderId);
        if (o == null || !o.merchantRef().equals(merchantRef)) {
            return null;
        }
        List<ProviderPayment> list = payments.values().stream().filter(p -> p.orderId().equals(o.id()))
                .map(this::toProvider).toList();
        boolean paid = list.stream().anyMatch(p -> p.state() == PaymentState.CAPTURED);
        OrderState state = paid ? OrderState.PAID : clock.instant().isAfter(o.expiresAt()) ? OrderState.EXPIRED : OrderState.CREATED;
        return new ProviderOrder(o.id(), o.merchantRef(), o.amountPaise(), state, list);
    }

    @Override
    public ProviderSettlement fetchSettlement(String merchantRef, String externalSettlementId) {
        ProviderSettlement s = settlements.get(externalSettlementId);
        return s == null || !s.merchantRef().equals(merchantRef) ? null : s;
    }

    @Override
    public synchronized RefundResult refund(String merchantRef, String externalPaymentId, long amountPaise, String idempotencyKey) {
        String existing = refundByIdempotencyKey.get(idempotencyKey);
        if (existing != null) {
            MockRefund r = refunds.get(existing);
            return new RefundResult(r.id(), r.state());
        }
        MockPayment p = payments.get(externalPaymentId);
        if (p == null || !p.merchantRef().equals(merchantRef) || p.state() != PaymentState.CAPTURED) {
            throw new IllegalStateException("Mock provider: payment not refundable");
        }
        long already = refunds.values().stream().filter(r -> r.paymentId().equals(p.id()) && r.state() != RefundState.FAILED)
                .mapToLong(MockRefund::amountPaise).sum();
        if (already + amountPaise > p.amountPaise()) {
            throw new IllegalStateException("Mock provider: refund exceeds captured amount");
        }
        MockRefund r = new MockRefund("mock_rfnd_" + shortId(), p.id(), merchantRef, amountPaise, RefundState.PENDING);
        refunds.put(r.id(), r);
        refundByIdempotencyKey.put(idempotencyKey, r.id());
        return new RefundResult(r.id(), r.state());
    }

    // ------------------------------------------------------------------ simulator (checkout, refunds, settlements)

    public record CheckoutView(String externalOrderId, long amountPaise, boolean expired) {
    }

    public CheckoutView checkout(String externalOrderId) {
        MockOrder o = orders.get(externalOrderId);
        return o == null ? null : new CheckoutView(o.id(), o.amountPaise(), clock.instant().isAfter(o.expiresAt()));
    }

    public String merchantOf(String externalOrderId) {
        MockOrder o = orders.get(externalOrderId);
        return o == null ? null : o.merchantRef();
    }

    /** Simulates the payer finishing hosted checkout; returns the signed webhook the gateway would send. */
    public synchronized SignedWebhook completeCheckout(String externalOrderId, boolean success, String method) {
        MockOrder o = orders.get(externalOrderId);
        if (o == null) {
            throw new IllegalArgumentException("Unknown mock order");
        }
        MockPayment p = new MockPayment("mock_pay_" + shortId(), o.id(), o.merchantRef(), o.amountPaise(),
                success ? PaymentState.CAPTURED : PaymentState.FAILED);
        payments.put(p.id(), p);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderId", o.id());
        data.put("paymentId", p.id());
        data.put("amountPaise", p.amountPaise());
        data.put("currency", "INR");
        data.put("method", method == null ? "UPI" : method);
        if (!success) {
            data.put("reason", "PAYER_CANCELLED");
        }
        return event(success ? ProviderEvent.PAYMENT_CAPTURED : ProviderEvent.PAYMENT_FAILED, o.merchantRef(), data);
    }

    /** Moves a pending refund to its final state and returns the corresponding signed webhook. */
    public synchronized SignedWebhook finishRefund(String externalRefundId, boolean processed) {
        MockRefund r = refunds.get(externalRefundId);
        if (r == null) {
            throw new IllegalArgumentException("Unknown mock refund");
        }
        MockRefund done = new MockRefund(r.id(), r.paymentId(), r.merchantRef(), r.amountPaise(),
                processed ? RefundState.PROCESSED : RefundState.FAILED);
        refunds.put(r.id(), done);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("refundId", r.id());
        data.put("paymentId", r.paymentId());
        data.put("amountPaise", r.amountPaise());
        return event(processed ? ProviderEvent.REFUND_PROCESSED : ProviderEvent.REFUND_FAILED, r.merchantRef(), data);
    }

    /** Simulates a lost dispute: the full captured amount is taken back. */
    public synchronized SignedWebhook chargeback(String externalPaymentId) {
        MockPayment p = payments.get(externalPaymentId);
        if (p == null) {
            throw new IllegalArgumentException("Unknown mock payment");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("paymentId", p.id());
        data.put("disputeId", "mock_dsp_" + shortId());
        data.put("amountPaise", p.amountPaise());
        data.put("reason", "DISPUTE_LOST");
        return event(ProviderEvent.CHARGEBACK, p.merchantRef(), data);
    }

    /**
     * Settles every captured payment and processed refund of the merchant not yet settled.
     * Fee = {@code feeBasisPoints} of each capture, rounded half-up to the paisa.
     */
    public synchronized SignedWebhook settle(String merchantRef, int feeBasisPoints, LocalDate settledOn) {
        List<SettlementLine> lines = new ArrayList<>();
        long gross = 0;
        long fees = 0;
        long refunded = 0;
        for (MockPayment p : payments.values()) {
            if (p.merchantRef().equals(merchantRef) && p.state() == PaymentState.CAPTURED && settledIds.putIfAbsent(p.id(), true) == null) {
                lines.add(new SettlementLine(SettlementLine.PAYMENT, p.id(), p.amountPaise()));
                gross += p.amountPaise();
                fees += (p.amountPaise() * feeBasisPoints + 5_000) / 10_000;
            }
        }
        for (MockRefund r : refunds.values()) {
            if (r.merchantRef().equals(merchantRef) && r.state() == RefundState.PROCESSED && settledIds.putIfAbsent(r.id(), true) == null) {
                lines.add(new SettlementLine(SettlementLine.REFUND, r.id(), r.amountPaise()));
                refunded += r.amountPaise();
            }
        }
        ProviderSettlement s = new ProviderSettlement("mock_setl_" + shortId(), merchantRef, gross, fees, refunded,
                gross - fees - refunded, settledOn == null ? LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE)) : settledOn,
                List.copyOf(lines));
        settlements.put(s.externalSettlementId(), s);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("settlementId", s.externalSettlementId());
        data.put("netPaise", s.netPaise());
        return event(ProviderEvent.SETTLEMENT_PROCESSED, merchantRef, data);
    }

    /** Registers an arbitrary settlement (tests: discrepancies). */
    public void putSettlement(ProviderSettlement s) {
        settlements.put(s.externalSettlementId(), s);
    }

    /** Builds and signs an event with a fresh id. */
    public SignedWebhook event(String type, String merchantRef, Map<String, Object> data) {
        return eventWithId("mock_evt_" + shortId(), type, merchantRef, data, clock.instant());
    }

    public SignedWebhook eventWithId(String eventId, String type, String merchantRef, Map<String, Object> data, Instant signedAt) {
        ObjectNode root = json.createObjectNode();
        root.put("id", eventId);
        root.put("type", type);
        root.put("createdAt", clock.instant().toString());
        root.put("merchantRef", merchantRef);
        root.set("data", json.valueToTree(data));
        try {
            return sign(json.writeValueAsBytes(root), signedAt);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public SignedWebhook sign(byte[] body, Instant at) {
        String ts = Long.toString(at.getEpochSecond());
        return new SignedWebhook(body, Map.of(TIMESTAMP_HEADER, ts, SIGNATURE_HEADER, hmac(ts, body)));
    }

    // ------------------------------------------------------------------ helpers

    private ProviderPayment toProvider(MockPayment p) {
        return new ProviderPayment(p.id(), p.orderId(), p.merchantRef(), p.amountPaise(), "INR", p.state(), "UPI");
    }

    private String hmac(String ts, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            mac.update(ts.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) '.');
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String header(Map<String, String> headers, String name) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static String text(JsonNode root, String field) {
        JsonNode n = root.get(field);
        if (n == null || !n.isTextual() || n.asText().isBlank() || n.asText().length() > 100) {
            throw new WebhookVerificationException("WEBHOOK_PAYLOAD_INVALID", "Missing field " + field);
        }
        return n.asText();
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
