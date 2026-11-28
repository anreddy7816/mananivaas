package com.mananivaas.payments.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

class MockPaymentProviderTest {
    final Clock clock = Clock.fixed(Instant.parse("2026-11-05T10:00:00Z"), ZoneOffset.UTC);
    final MockPaymentProvider mock = new MockPaymentProvider("unit-test-secret-0123456789abcdefghij", Duration.ofMinutes(5), clock,
            new ObjectMapper());

    @Test
    void signedEventVerifiesAndParses() {
        var order = mock.createOrder(new PaymentProvider.OrderRequest("m1", "our-order-1", 250000, "INR", clock.instant().plusSeconds(600)));
        // retries with the same receipt reference return the same provider order
        assertThat(mock.createOrder(new PaymentProvider.OrderRequest("m1", "our-order-1", 250000, "INR", clock.instant()))
                .externalOrderId()).isEqualTo(order.externalOrderId());
        var hook = mock.completeCheckout(order.externalOrderId(), true, "UPI");
        var ev = mock.verifyWebhook(hook.body(), hook.headers());
        assertThat(ev.type()).isEqualTo(PaymentProvider.ProviderEvent.PAYMENT_CAPTURED);
        assertThat(ev.merchantRef()).isEqualTo("m1");
        assertThat(ev.data()).containsEntry("amountPaise", "250000").containsEntry("orderId", order.externalOrderId());
        var fetched = mock.fetchPayment("m1", ev.data().get("paymentId"));
        assertThat(fetched.state()).isEqualTo(PaymentProvider.PaymentState.CAPTURED);
        assertThat(mock.fetchPayment("other-merchant", ev.data().get("paymentId"))).isNull();
    }

    @Test
    void rejectsTamperingWrongSecretAndReplays() {
        var hook = mock.event("payment.captured", "m1", Map.of("orderId", "o", "paymentId", "p", "amountPaise", 1));
        byte[] changed = new String(hook.body(), StandardCharsets.UTF_8).replace("\"m1\"", "\"m2\"").getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> mock.verifyWebhook(changed, hook.headers()))
                .isInstanceOf(WebhookVerificationException.class).hasMessageContaining("Signature");

        var other = new MockPaymentProvider("another-secret-0123456789abcdefghijkl", Duration.ofMinutes(5), clock, new ObjectMapper());
        var foreign = other.event("payment.captured", "m1", Map.of());
        assertThatThrownBy(() -> mock.verifyWebhook(foreign.body(), foreign.headers())).isInstanceOf(WebhookVerificationException.class);

        var old = mock.sign(hook.body(), clock.instant().minus(Duration.ofMinutes(6)));
        assertThatThrownBy(() -> mock.verifyWebhook(old.body(), old.headers()))
                .isInstanceOf(WebhookVerificationException.class)
                .satisfies(e -> assertThat(((WebhookVerificationException) e).code()).isEqualTo("WEBHOOK_TIMESTAMP_OUT_OF_RANGE"));

        Map<String, String> upper = new HashMap<>();
        hook.headers().forEach((k, v) -> upper.put(k.toUpperCase(), v));
        assertThat(mock.verifyWebhook(hook.body(), upper).type()).isEqualTo("payment.captured"); // header names are case-insensitive

        assertThatThrownBy(() -> new MockPaymentProvider("short", Duration.ofMinutes(5), clock, new ObjectMapper()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void refundsCannotExceedTheCaptureAndAreIdempotentPerKey() {
        var order = mock.createOrder(new PaymentProvider.OrderRequest("m1", "our-order-2", 100000, "INR", clock.instant().plusSeconds(60)));
        var hook = mock.completeCheckout(order.externalOrderId(), true, null);
        String paymentId = mock.verifyWebhook(hook.body(), hook.headers()).data().get("paymentId");
        assertThat(paymentId).isNotNull();
        var r1 = mock.refund("m1", paymentId, 60000, "k1");
        assertThat(mock.refund("m1", paymentId, 60000, "k1").externalRefundId()).isEqualTo(r1.externalRefundId());
        assertThatThrownBy(() -> mock.refund("m1", paymentId, 50000, "k2")).isInstanceOf(IllegalStateException.class);
    }
}
