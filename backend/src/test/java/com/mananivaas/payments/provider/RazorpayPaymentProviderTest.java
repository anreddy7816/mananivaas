package com.mananivaas.payments.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Razorpay adapter against Razorpay's documented contracts (ADR-0011), with a mock HTTP server. Sample
 * payload shapes follow the documentation; no live account is contacted.
 */
class RazorpayPaymentProviderTest {
    static final String ACC = "acc_TestSociety01";
    static final String KEY_ID = "rzp_test_ABCDEF123456";
    static final String KEY_SECRET = "test_key_secret_value";
    static final String WEBHOOK_SECRET = "test_webhook_secret_value";
    final Clock clock = Clock.fixed(Instant.parse("2026-11-28T06:00:00Z"), ZoneOffset.UTC);
    final ObjectMapper json = new ObjectMapper();

    MockRestServiceServer server;
    RazorpayPaymentProvider rzp;

    static RazorpayProperties props(String keyId, boolean live) {
        return new RazorpayProperties(true, "https://api.razorpay.com/v1", live, java.time.Duration.ofSeconds(5), "Green View",
                Map.of(ACC, new RazorpayProperties.Account(keyId, KEY_SECRET, WEBHOOK_SECRET)));
    }

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.razorpay.com/v1");
        server = MockRestServiceServer.bindTo(builder).build();
        rzp = new RazorpayPaymentProvider(props(KEY_ID, false), builder.build(), json, clock);
    }

    @Test
    void createsOrderWithBasicAuthPaiseAndShortUniqueReceipt() {
        String basic = "Basic " + Base64.getEncoder().encodeToString((KEY_ID + ":" + KEY_SECRET).getBytes(StandardCharsets.UTF_8));
        server.expect(requestTo("https://api.razorpay.com/v1/orders")).andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", basic))
                .andExpect(content().json("{\"amount\":250000,\"currency\":\"INR\",\"receipt\":\"0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e\"}"))
                .andRespond(withSuccess("{\"id\":\"order_RB58MiP5SPFYyM\",\"entity\":\"order\",\"amount\":250000,\"amount_paid\":0,"
                        + "\"amount_due\":250000,\"currency\":\"INR\",\"receipt\":\"0b1c2d3e4f5a6b7c8d9e0f1a2b3c4d5e\",\"status\":\"created\","
                        + "\"attempts\":0,\"notes\":{},\"created_at\":1756455561,\"offer_id\":null}", MediaType.APPLICATION_JSON));
        PaymentProvider.CreatedOrder o = rzp.createOrder(new PaymentProvider.OrderRequest(ACC, "0b1c2d3e-4f5a-6b7c-8d9e-0f1a2b3c4d5e",
                250000, "INR", clock.instant().plusSeconds(1800)));
        assertThat(o.externalOrderId()).isEqualTo("order_RB58MiP5SPFYyM");
        assertThat(o.checkout()).containsEntry("provider", "RAZORPAY").containsEntry("keyId", KEY_ID)
                .containsEntry("amountPaise", "250000").doesNotContainValue(KEY_SECRET);
        server.verify();
    }

    @Test
    void mapsPaymentsAndOrderPaymentsAndTreatsUnknownIdsAsAbsent() {
        server.expect(requestTo("https://api.razorpay.com/v1/payments/pay_DG4ZdRK8ZnXC3k"))
                .andRespond(withSuccess("{\"id\":\"pay_DG4ZdRK8ZnXC3k\",\"entity\":\"payment\",\"amount\":250000,\"currency\":\"INR\","
                        + "\"status\":\"captured\",\"order_id\":\"order_X\",\"method\":\"upi\",\"captured\":true,\"email\":\"someone@x.test\"}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.razorpay.com/v1/payments/pay_missing"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"code\":\"BAD_REQUEST_ERROR\",\"description\":\"The id provided does not exist\"}}"));
        server.expect(requestTo("https://api.razorpay.com/v1/orders/order_X/payments"))
                .andRespond(withSuccess("{\"entity\":\"collection\",\"count\":2,\"items\":["
                        + "{\"id\":\"pay_1\",\"amount\":250000,\"currency\":\"INR\",\"status\":\"failed\",\"order_id\":\"order_X\"},"
                        + "{\"id\":\"pay_2\",\"amount\":250000,\"currency\":\"INR\",\"status\":\"captured\",\"order_id\":\"order_X\"}]}",
                        MediaType.APPLICATION_JSON));
        PaymentProvider.ProviderPayment p = rzp.fetchPayment(ACC, "pay_DG4ZdRK8ZnXC3k");
        assertThat(p.state()).isEqualTo(PaymentProvider.PaymentState.CAPTURED);
        assertThat(p.externalOrderId()).isEqualTo("order_X");
        assertThat(p.amountPaise()).isEqualTo(250000);
        assertThat(rzp.fetchPayment(ACC, "pay_missing")).isNull();
        PaymentProvider.ProviderOrder o = rzp.fetchOrder(ACC, "order_X");
        assertThat(o.state()).isEqualTo(PaymentProvider.OrderState.PAID);
        assertThat(o.payments()).extracting(PaymentProvider.ProviderPayment::state)
                .containsExactly(PaymentProvider.PaymentState.FAILED, PaymentProvider.PaymentState.CAPTURED);
    }

    @Test
    void refundsUseTheIdempotencyHeader() {
        server.expect(requestTo("https://api.razorpay.com/v1/payments/pay_29QQoUBi66xm2f/refund")).andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Refund-Idempotency", "550e8400-e29b-41d4-a716-446655440000"))
                .andExpect(content().json("{\"amount\":50000,\"speed\":\"normal\"}"))
                .andRespond(withSuccess("{\"id\":\"rfnd_FP8QHiV938haTz\",\"entity\":\"refund\",\"amount\":50000,\"currency\":\"INR\","
                        + "\"payment_id\":\"pay_29QQoUBi66xm2f\",\"status\":\"pending\",\"speed_requested\":\"normal\"}", MediaType.APPLICATION_JSON));
        PaymentProvider.RefundResult r = rzp.refund(ACC, "pay_29QQoUBi66xm2f", 50000, "550e8400-e29b-41d4-a716-446655440000");
        assertThat(r.externalRefundId()).isEqualTo("rfnd_FP8QHiV938haTz");
        assertThat(r.state()).isEqualTo(PaymentProvider.RefundState.PENDING);
        assertThatThrownBy(() -> rzp.refund(ACC, "pay_1", 1, "short")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void settlementIsAssembledFromSettlementAndReconItemsOfItsDay() {
        // 2026-11-27 10:00 IST
        long createdAt = Instant.parse("2026-11-27T04:30:00Z").getEpochSecond();
        server.expect(requestTo("https://api.razorpay.com/v1/settlements/setl_DGlQ1Rj8os78Ec"))
                .andRespond(withSuccess("{\"id\":\"setl_DGlQ1Rj8os78Ec\",\"entity\":\"settlement\",\"amount\":192200,\"status\":\"processed\","
                        + "\"fees\":0,\"tax\":0,\"utr\":\"1568176960vxp0rj\",\"created_at\":" + createdAt + "}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.razorpay.com/v1/settlements/recon/combined?year=2026&month=11&day=27&count=1000&skip=0"))
                .andRespond(withSuccess("{\"entity\":\"collection\",\"count\":4,\"items\":["
                        + "{\"entity_id\":\"pay_A\",\"type\":\"payment\",\"debit\":0,\"credit\":97100,\"amount\":100000,\"fee\":2900,\"tax\":0,\"settlement_id\":\"setl_DGlQ1Rj8os78Ec\"},"
                        + "{\"entity_id\":\"pay_B\",\"type\":\"payment\",\"debit\":0,\"credit\":145100,\"amount\":150000,\"fee\":4900,\"tax\":0,\"settlement_id\":\"setl_DGlQ1Rj8os78Ec\"},"
                        + "{\"entity_id\":\"rfnd_C\",\"type\":\"refund\",\"debit\":50000,\"credit\":0,\"amount\":50000,\"fee\":0,\"tax\":0,\"settlement_id\":\"setl_DGlQ1Rj8os78Ec\"},"
                        + "{\"entity_id\":\"pay_other\",\"type\":\"payment\",\"debit\":0,\"credit\":1000,\"amount\":1000,\"fee\":0,\"tax\":0,\"settlement_id\":\"setl_other\"}]}",
                        MediaType.APPLICATION_JSON));
        PaymentProvider.ProviderSettlement s = rzp.fetchSettlement(ACC, "setl_DGlQ1Rj8os78Ec");
        assertThat(s.grossPaise()).isEqualTo(250000);
        assertThat(s.feesPaise()).isEqualTo(7800);
        assertThat(s.refundsPaise()).isEqualTo(50000);
        assertThat(s.netPaise()).isEqualTo(192200);
        assertThat(s.grossPaise() - s.feesPaise() - s.refundsPaise()).isEqualTo(s.netPaise());
        assertThat(s.lines()).hasSize(3);
        assertThat(s.settledOn()).hasToString("2026-11-27");
    }

    @Test
    void webhookSignatureIsVerifiedOnTheRawBodyAndEventsAreMapped() throws Exception {
        long created = clock.instant().getEpochSecond();
        String body = "{\"entity\":\"event\",\"account_id\":\"" + ACC + "\",\"event\":\"payment.captured\",\"contains\":[\"payment\"],"
                + "\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_DESlfW9H8K9uqM\",\"entity\":\"payment\",\"amount\":250000,"
                + "\"currency\":\"INR\",\"status\":\"captured\",\"order_id\":\"order_DESlLckIVRkHWj\",\"method\":\"upi\",\"captured\":true,"
                + "\"email\":\"payer@x.test\",\"contact\":\"+919999999999\"}}},\"created_at\":" + created + "}";
        byte[] raw = body.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = new HashMap<>();
        headers.put("X-Razorpay-Signature", RazorpayPaymentProvider.hmacHex(WEBHOOK_SECRET, raw));
        headers.put("x-razorpay-event-id", "KRXMsDzU1Xk5i2");
        PaymentProvider.ProviderEvent ev = rzp.verifyWebhook(raw, headers);
        assertThat(ev.externalEventId()).isEqualTo("KRXMsDzU1Xk5i2");
        assertThat(ev.type()).isEqualTo(PaymentProvider.ProviderEvent.PAYMENT_CAPTURED);
        assertThat(ev.merchantRef()).isEqualTo(ACC);
        assertThat(ev.data()).containsEntry("orderId", "order_DESlLckIVRkHWj").containsEntry("paymentId", "pay_DESlfW9H8K9uqM")
                .containsEntry("amountPaise", "250000").containsEntry("currency", "INR");
        assertThat(ev.data().toString()).doesNotContain("payer@x.test", "9999999999"); // no payer PII leaves the adapter

        // one changed byte, a reformatted body, a foreign account or a missing event id are all rejected
        byte[] tampered = body.replace("250000", "250001").getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> rzp.verifyWebhook(tampered, headers)).hasMessageContaining("Signature");
        byte[] reformatted = json.writeValueAsBytes(json.readTree(raw));
        if (!java.util.Arrays.equals(reformatted, raw)) {
            assertThatThrownBy(() -> rzp.verifyWebhook(reformatted, headers)).isInstanceOf(WebhookVerificationException.class);
        }
        byte[] foreign = body.replace(ACC, "acc_SomeoneElse").getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> rzp.verifyWebhook(foreign, headers))
                .satisfies(e -> assertThat(((WebhookVerificationException) e).code()).isEqualTo("WEBHOOK_UNKNOWN_ACCOUNT"));
        assertThatThrownBy(() -> rzp.verifyWebhook(raw, Map.of("X-Razorpay-Signature", headers.get("X-Razorpay-Signature"))))
                .isInstanceOf(WebhookVerificationException.class);
        // a correctly signed but very old event is refused (no signed timestamp header exists)
        String old = body.replace("\"created_at\":" + created, "\"created_at\":" + (created - 8 * 86400));
        byte[] oldRaw = old.getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> rzp.verifyWebhook(oldRaw, Map.of("x-razorpay-signature", RazorpayPaymentProvider.hmacHex(WEBHOOK_SECRET, oldRaw),
                "x-razorpay-event-id", "E2"))).satisfies(e -> assertThat(((WebhookVerificationException) e).code())
                .isEqualTo("WEBHOOK_TIMESTAMP_OUT_OF_RANGE"));
    }

    @Test
    void refundAndDisputeEventsAreMapped() {
        long created = clock.instant().getEpochSecond();
        String refund = "{\"entity\":\"event\",\"account_id\":\"" + ACC + "\",\"event\":\"refund.processed\",\"contains\":[\"refund\",\"payment\"],"
                + "\"payload\":{\"refund\":{\"entity\":{\"id\":\"rfnd_DfjjhJC6eDvUAi\",\"amount\":50000,\"currency\":\"INR\","
                + "\"payment_id\":\"pay_DEApNNTR6xmqJy\",\"status\":\"processed\"}},\"payment\":{\"entity\":{\"id\":\"pay_DEApNNTR6xmqJy\"}}},"
                + "\"created_at\":" + created + "}";
        String dispute = "{\"entity\":\"event\",\"account_id\":\"" + ACC + "\",\"event\":\"payment.dispute.lost\",\"contains\":[\"payment\",\"dispute\"],"
                + "\"payload\":{\"payment\":{\"entity\":{\"id\":\"pay_EFtmUsbwpXwBH9\"}},\"dispute\":{\"entity\":{\"id\":\"disp_EsIAlDcoUr8CaQ\","
                + "\"payment_id\":\"pay_EFtmUsbwpXwBH9\",\"amount\":39000,\"amount_deducted\":39000,\"status\":\"lost\",\"phase\":\"chargeback\","
                + "\"reason_code\":\"pre_arbitration\"}}},\"created_at\":" + created + "}";
        PaymentProvider.ProviderEvent r = verify(refund, "E-r");
        assertThat(r.type()).isEqualTo(PaymentProvider.ProviderEvent.REFUND_PROCESSED);
        assertThat(r.data()).containsEntry("refundId", "rfnd_DfjjhJC6eDvUAi").containsEntry("amountPaise", "50000");
        PaymentProvider.ProviderEvent d = verify(dispute, "E-d");
        assertThat(d.type()).isEqualTo(PaymentProvider.ProviderEvent.CHARGEBACK);
        assertThat(d.data()).containsEntry("paymentId", "pay_EFtmUsbwpXwBH9").containsEntry("disputeId", "disp_EsIAlDcoUr8CaQ")
                .containsEntry("amountPaise", "39000");
        PaymentProvider.ProviderEvent other = verify(refund.replace("refund.processed", "order.paid"), "E-o");
        assertThat(other.type()).isEqualTo("order.paid"); // stored, then ignored as unsupported
    }

    @Test
    void checkoutSignatureAndLiveKeyGuard() {
        String sig = RazorpayPaymentProvider.hmacHex(KEY_SECRET, "order_X|pay_Y".getBytes(StandardCharsets.UTF_8));
        assertThat(rzp.verifyCheckoutReturn(ACC, "order_X", "pay_Y", sig)).isTrue();
        assertThat(rzp.verifyCheckoutReturn(ACC, "order_Z", "pay_Y", sig)).isFalse();
        assertThat(rzp.verifyCheckoutReturn("acc_unknown", "order_X", "pay_Y", sig)).isFalse();
        assertThat(rzp.supportsMerchant(ACC)).isTrue();
        assertThat(rzp.requiresVerification()).isTrue();
        assertThat(RazorpayPaymentProvider.receipt("0b1c2d3e-4f5a-6b7c-8d9e-0f1a2b3c4d5e")).hasSize(32).doesNotContain("-");
        assertThatThrownBy(() -> new RazorpayPaymentProvider(props("rzp_live_ABCDEF", false), RestClient.create(), json, clock))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("live key");
        new RazorpayPaymentProvider(props("rzp_live_ABCDEF", true), RestClient.create(), json, clock); // only with owner approval
    }

    private PaymentProvider.ProviderEvent verify(String body, String eventId) {
        byte[] raw = body.getBytes(StandardCharsets.UTF_8);
        return rzp.verifyWebhook(raw, Map.of("x-razorpay-signature", RazorpayPaymentProvider.hmacHex(WEBHOOK_SECRET, raw),
                "x-razorpay-event-id", eventId));
    }
}
