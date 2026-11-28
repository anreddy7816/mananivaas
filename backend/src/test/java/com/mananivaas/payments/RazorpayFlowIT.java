package com.mananivaas.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.Fixtures;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Razorpay sandbox flow through the real pipeline, with a local stub standing in for api.razorpay.com.
 * Request/response shapes follow Razorpay's documentation (ADR-0011).
 */
class RazorpayFlowIT extends AbstractIntegrationTest {
    static final String ACC = "acc_FlowSociety01";
    static final String KEY_ID = "rzp_test_FLOW000001";
    static final String KEY_SECRET = "flow_key_secret";
    static final String WEBHOOK_SECRET = "flow_webhook_secret";
    static final LocalDate PERIOD = LocalDate.now(ZoneId.of("Asia/Kolkata")).withDayOfMonth(1);

    /** "METHOD /path" -> JSON response; every request is recorded. */
    static final Map<String, String> RESPONSES = new ConcurrentHashMap<>();
    static final List<String> REQUESTS = java.util.Collections.synchronizedList(new ArrayList<>());
    static HttpServer stub;

    @DynamicPropertySource
    static void razorpay(DynamicPropertyRegistry r) throws IOException {
        if (stub == null) {
            stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stub.createContext("/v1/", ex -> {
                String key = ex.getRequestMethod() + " " + ex.getRequestURI().getPath();
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                REQUESTS.add(key + " auth=" + ex.getRequestHeaders().getFirst("Authorization") + " idem="
                        + ex.getRequestHeaders().getFirst("X-Refund-Idempotency") + " body=" + body);
                String res = RESPONSES.get(key);
                byte[] out = (res == null ? "{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"The id provided does not exist\"}}"
                        : res).getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(res == null ? 400 : 200, out.length);
                ex.getResponseBody().write(out);
                ex.close();
            });
            stub.start();
        }
        r.add("app.payments.razorpay.enabled", () -> "true");
        r.add("app.payments.razorpay.base-url", () -> "http://127.0.0.1:" + stub.getAddress().getPort() + "/v1");
        r.add("app.payments.razorpay.accounts." + ACC + ".key-id", () -> KEY_ID);
        r.add("app.payments.razorpay.accounts." + ACC + ".key-secret", () -> KEY_SECRET);
        r.add("app.payments.razorpay.accounts." + ACC + ".webhook-secret", () -> WEBHOOK_SECRET);
    }

    @AfterAll
    static void stopStub() {
        if (stub != null) {
            stub.stop(0);
            stub = null;
        }
    }

    Fixtures.Society s;
    BillingApi admin;
    BillingApi resident;
    UUID bank;
    UUID clearing;

    @BeforeEach
    void setUp() throws Exception {
        RESPONSES.clear();
        REQUESTS.clear();
        s = fixtures.society("RZP-A");
        admin = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.admin().getEmail()));
        resident = admin.as(fixtures.login(mvc, s.resident1().getEmail()));
        bank = admin.account("SB account", "BANK", "0.00");
        clearing = admin.account("Razorpay clearing", "CLEARING", "0.00");
        admin.fixedRule("2500.00", 10, "2026-01-01");
        admin.generate(PERIOD.toString());
    }

    @Test
    void linkNeedsPlatformVerificationThenOrderWebhookRefundAndSettlementWork() throws Exception {
        // Linking: unknown accounts are refused; a configured one waits for platform verification.
        assertThat(admin.post("/gateway-accounts", Map.of("provider", "RAZORPAY", "clearingAccountId", clearing,
                "settlementAccountId", bank, "merchantRef", "acc_NotConfigured"), null).getResponse().getContentAsString())
                .contains("PROVIDER_ACCOUNT_NOT_CONFIGURED");
        JsonNode link = admin.ok(admin.post("/gateway-accounts", Map.of("provider", "RAZORPAY", "clearingAccountId", clearing,
                "settlementAccountId", bank, "merchantRef", ACC), null));
        assertThat(link.get("status").asText()).isEqualTo("PENDING_VERIFICATION");
        assertThat(resident.get("/online-payments/availability").get("onlinePaymentsEnabled").asBoolean()).isFalse();
        String linkId = link.get("id").asText();
        assertThat(activate(linkId, fixtures.login(mvc, s.admin().getEmail())).getResponse().getStatus()).isEqualTo(403); // society admin: no
        String platform = fixtures.login(mvc, fixtures.superAdmin("platform-rzp@test.test").getEmail());
        assertThat(activate(linkId, platform).getResponse().getStatus()).isEqualTo(200);
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action = 'GATEWAY_ACCOUNT_VERIFIED'")).isEqualTo(1);

        // Order: created at Razorpay with basic auth and our receipt; browser gets only public checkout fields.
        RESPONSES.put("POST /v1/orders", "{\"id\":\"order_FLOW1\",\"entity\":\"order\",\"amount\":250000,\"amount_paid\":0,"
                + "\"amount_due\":250000,\"currency\":\"INR\",\"status\":\"created\",\"attempts\":0,\"created_at\":1756455561}");
        String invoice = admin.get("/invoices?flatId=" + s.flat1().getId()).get("items").get(0).get("id").asText();
        JsonNode order = resident.ok(resident.post("/payment-orders", Map.of("invoiceIds", List.of(invoice), "amount", "2500.00"), "rzp-order-0001"));
        assertThat(order.get("checkout").get("provider").asText()).isEqualTo("RAZORPAY");
        assertThat(order.get("checkout").get("keyId").asText()).isEqualTo(KEY_ID);
        assertThat(order.get("checkout").toString()).doesNotContain(KEY_SECRET);
        assertThat(REQUESTS.get(REQUESTS.size() - 1)).contains("POST /v1/orders", "auth=Basic ", "\"amount\":250000", "\"currency\":\"INR\"");
        String orderId = order.get("orderId").asText();

        // A forged checkout return is refused; nothing is paid by the browser.
        assertThat(resident.post("/payment-orders/" + orderId + "/checkout-return", Map.of("paymentId", "pay_FLOW1",
                "signature", "00ff"), null).getResponse().getContentAsString()).contains("CHECKOUT_SIGNATURE_INVALID");

        // The verified webhook records the capture only after Razorpay confirms it server-side.
        RESPONSES.put("GET /v1/payments/pay_FLOW1", "{\"id\":\"pay_FLOW1\",\"entity\":\"payment\",\"amount\":250000,\"currency\":\"INR\","
                + "\"status\":\"captured\",\"order_id\":\"order_FLOW1\",\"method\":\"upi\",\"captured\":true}");
        String captured = event("payment.captured", "{\"payment\":{\"entity\":{\"id\":\"pay_FLOW1\",\"entity\":\"payment\",\"amount\":250000,"
                + "\"currency\":\"INR\",\"status\":\"captured\",\"order_id\":\"order_FLOW1\",\"method\":\"upi\",\"captured\":true}}}");
        assertThat(deliver(captured, "evt_cap_1", sign(captured)).getResponse().getContentAsString()).contains("ACCEPTED");
        assertThat(deliver(captured, "evt_cap_1", sign(captured)).getResponse().getContentAsString()).contains("DUPLICATE");
        assertThat(deliver(captured, "evt_cap_2", "deadbeef").getResponse().getStatus()).isEqualTo(401);
        JsonNode paid = resident.get("/payment-orders/" + orderId);
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        String paymentId = paid.get("payments").get(0).get("paymentId").asText();
        assertThat(paid.get("payments").get(0).get("receiptNo").asText()).startsWith("RCP-");

        // A genuine checkout return (signed with the key secret) is accepted and changes nothing further.
        RESPONSES.put("GET /v1/orders/order_FLOW1/payments", "{\"entity\":\"collection\",\"count\":1,\"items\":[{\"id\":\"pay_FLOW1\","
                + "\"amount\":250000,\"currency\":\"INR\",\"status\":\"captured\",\"order_id\":\"order_FLOW1\"}]}");
        String sig = hmac(KEY_SECRET, "order_FLOW1|pay_FLOW1");
        assertThat(resident.ok(resident.post("/payment-orders/" + orderId + "/checkout-return", Map.of("paymentId", "pay_FLOW1",
                "signature", sig), null)).get("status").asText()).isEqualTo("PAID");
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isEqualTo(1);

        // Refund: Razorpay accepts it (pending); the refund.processed webhook applies it.
        RESPONSES.put("POST /v1/payments/pay_FLOW1/refund", "{\"id\":\"rfnd_FLOW1\",\"entity\":\"refund\",\"amount\":50000,\"currency\":\"INR\","
                + "\"payment_id\":\"pay_FLOW1\",\"status\":\"pending\",\"speed_requested\":\"normal\"}");
        admin.post("/payments/" + paymentId + "/refunds", Map.of("amount", "500.00", "reason", "Overcharged"), "rzp-refund-0001");
        assertThat(REQUESTS.stream().filter(r -> r.startsWith("POST /v1/payments/pay_FLOW1/refund")).findFirst().orElseThrow())
                .contains("idem=", "\"amount\":50000", "\"speed\":\"normal\"");
        assertThat(admin.get("/payments/" + paymentId).get("status").asText()).isEqualTo("CONFIRMED");
        String refunded = event("refund.processed", "{\"refund\":{\"entity\":{\"id\":\"rfnd_FLOW1\",\"amount\":50000,\"currency\":\"INR\","
                + "\"payment_id\":\"pay_FLOW1\",\"status\":\"processed\"}},\"payment\":{\"entity\":{\"id\":\"pay_FLOW1\"}}}");
        deliver(refunded, "evt_rfnd_1", sign(refunded));
        assertThat(admin.get("/payments/" + paymentId).get("status").asText()).isEqualTo("PARTIALLY_REFUNDED");

        // Settlement imported by id: gross 2,500 − fee 59 − refund 500 = net 1,941 reconciles and moves money to the bank.
        long created = Instant.now().getEpochSecond();
        RESPONSES.put("GET /v1/settlements/setl_FLOW1", "{\"id\":\"setl_FLOW1\",\"entity\":\"settlement\",\"amount\":194100,"
                + "\"status\":\"processed\",\"fees\":0,\"tax\":0,\"utr\":\"UTRFLOW1\",\"created_at\":" + created + "}");
        RESPONSES.put("GET /v1/settlements/recon/combined", "{\"entity\":\"collection\",\"count\":2,\"items\":["
                + "{\"entity_id\":\"pay_FLOW1\",\"type\":\"payment\",\"debit\":0,\"credit\":244100,\"amount\":250000,\"fee\":5900,\"tax\":0,\"settlement_id\":\"setl_FLOW1\"},"
                + "{\"entity_id\":\"rfnd_FLOW1\",\"type\":\"refund\",\"debit\":50000,\"credit\":0,\"amount\":50000,\"fee\":0,\"tax\":0,\"settlement_id\":\"setl_FLOW1\"}]}");
        assertThat(admin.ok(admin.post("/settlements/import", Map.of("externalSettlementId", "setl_FLOW1"), null)).get("status").asText())
                .isEqualTo("ACCEPTED");
        JsonNode st = admin.get("/settlements").get("items").get(0);
        assertThat(st.get("status").asText()).as(st.toString()).isEqualTo("RECORDED");
        assertThat(st.get("net").asText()).isEqualTo("1941.00");
        assertThat(st.get("fees").asText()).isEqualTo("59.00");
        assertThat(balance(bank)).isEqualTo("1941.00");
        assertThat(balance(clearing)).isEqualTo("0.00");
    }

    // ------------------------------------------------------------------ helpers

    private MvcResult activate(String linkId, String token) throws Exception {
        return mvc.perform(post("/api/v1/platform/gateway-accounts/" + s.id() + "/" + linkId + "/activate")
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(toJson(Map.of("kycVerified", true, "directSettlementVerified", true, "note", "Sandbox account verified")))).andReturn();
    }

    private static String event(String type, String payload) {
        return "{\"entity\":\"event\",\"account_id\":\"" + ACC + "\",\"event\":\"" + type + "\",\"contains\":[],\"payload\":" + payload
                + ",\"created_at\":" + Instant.now().getEpochSecond() + "}";
    }

    private static String sign(String body) {
        return hmac(WEBHOOK_SECRET, body);
    }

    private MvcResult deliver(String body, String eventId, String signature) throws Exception {
        return mvc.perform(post("/api/v1/webhooks/payments/razorpay").contentType(MediaType.APPLICATION_JSON)
                .header("X-Razorpay-Signature", signature).header("x-razorpay-event-id", eventId)
                .content(body.getBytes(StandardCharsets.UTF_8))).andReturn();
    }

    private static String hmac(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return java.util.HexFormat.of().formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String balance(UUID accountId) throws Exception {
        for (JsonNode a : admin.get("/accounts")) {
            if (a.get("id").asText().equals(accountId.toString())) {
                return a.get("balance").asText();
            }
        }
        throw new AssertionError("account not listed");
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }
}
