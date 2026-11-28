package com.mananivaas.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.mananivaas.notifications.OutboundMessage;
import com.mananivaas.notifications.OutboxDispatcher;
import com.mananivaas.payments.provider.MockPaymentProvider;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.webhook.PaymentJobs;
import com.mananivaas.payments.webhook.WebhookService;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.BillingApi;
import com.mananivaas.support.Fixtures;

/**
 * M3 exit gate (spec §10/§11): mock provider orders, verified webhooks (duplicate, out-of-order,
 * tampered signature/amount/merchant), concurrent captures, refunds, chargebacks, settlements with
 * fees, missed-webhook recovery, dead letters, receipts and their PDFs.
 */
class OnlinePaymentsIT extends AbstractIntegrationTest {

    static final LocalDate CURRENT = LocalDate.now(ZoneId.of("Asia/Kolkata")).withDayOfMonth(1);
    static final LocalDate PREVIOUS = CURRENT.minusMonths(1);

    @Autowired
    MockPaymentProvider mock;
    @Autowired
    WebhookService webhooks;
    @Autowired
    PaymentJobs jobs;
    @Autowired
    OutboxDispatcher outbox;

    Fixtures.Society s;
    BillingApi admin;
    BillingApi treasurer;
    BillingApi resident1;
    BillingApi resident2;
    UUID clearing;
    UUID bank;
    String merchantRef;

    @BeforeEach
    void setUp() throws Exception {
        s = fixtures.society("ONL-A");
        admin = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, s.admin().getEmail()));
        treasurer = admin.as(fixtures.login(mvc, s.treasurer().getEmail()));
        resident1 = admin.as(fixtures.login(mvc, s.resident1().getEmail()));
        resident2 = admin.as(fixtures.login(mvc, s.resident2().getEmail()));
        bank = admin.account("SB account", "BANK", "1000.00");
        clearing = admin.account("Gateway clearing", "CLEARING", "0.00");
        admin.fixedRule("2500.00", 10, "2026-01-01");
        treasurer.generate(PREVIOUS.toString());
        treasurer.generate(CURRENT.toString());
        JsonNode link = admin.ok(admin.post("/gateway-accounts", Map.of("provider", "MOCK", "clearingAccountId", clearing,
                "settlementAccountId", bank), null));
        assertThat(link.get("status").asText()).isEqualTo("ACTIVE");
        merchantRef = link.get("merchantRef").asText();
    }

    // ------------------------------------------------------------------ happy path

    @Test
    void residentPaysOnlineOnlyAWebhookMarksItPaidThenReceiptIsIssued() throws Exception {
        assertThat(resident1.get("/online-payments/availability").get("onlinePaymentsEnabled").asBoolean()).isTrue();
        List<String> invoices = openInvoiceIds(s.flat1().getId());
        JsonNode order = resident1.ok(createOrder(resident1, invoices, "5000.00", "order-key-0001"));
        assertThat(order.get("status").asText()).isEqualTo("CREATED");
        assertThat(order.get("amount").asText()).isEqualTo("5000.00");
        String checkoutRef = order.get("checkout").get("checkoutRef").asText();

        // Returning from checkout (a browser redirect) changes nothing: still CREATED, invoices unpaid.
        JsonNode reloaded = resident1.get("/payment-orders/" + order.get("orderId").asText());
        assertThat(reloaded.get("status").asText()).isEqualTo("CREATED");
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("5000.00");

        // Same key + same body is idempotent; same key + different body is a conflict.
        JsonNode again = resident1.ok(createOrder(resident1, invoices, "5000.00", "order-key-0001"));
        assertThat(again.get("orderId").asText()).isEqualTo(order.get("orderId").asText());
        assertThat(createOrder(resident1, invoices, "4000.00", "order-key-0001").getResponse().getStatus()).isEqualTo(409);

        JsonNode delivered = completeCheckout(resident1, checkoutRef, "SUCCESS");
        assertThat(delivered.get("status").asText()).isEqualTo("ACCEPTED");

        JsonNode paid = resident1.get("/payment-orders/" + order.get("orderId").asText());
        assertThat(paid.get("status").asText()).isEqualTo("PAID");
        assertThat(paid.get("checkout").isNull()).isTrue();
        JsonNode orderPayment = paid.get("payments").get(0);
        assertThat(orderPayment.get("receiptNo").asText()).startsWith("RCP-");
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("0.00");
        assertThat(balance(clearing)).isEqualByComparingTo("5000.00");

        JsonNode payment = resident1.get("/payments/" + orderPayment.get("paymentId").asText());
        assertThat(payment.get("method").asText()).isEqualTo("ONLINE");
        assertThat(payment.get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(payment.get("receipt").get("status").asText()).isEqualTo("ISSUED");
        assertThat(count("SELECT count(*) FROM audit_events WHERE apartment_id = ? AND action = 'ONLINE_PAYMENT_CAPTURED'")).isEqualTo(1);

        // Receipt PDF in Telugu for the payer; neighbours get 404 (no existence disclosure).
        String receiptId = orderPayment.get("receiptId").asText();
        MvcResult pdf = resident1.getRaw("/receipts/" + receiptId + "/pdf?locale=te-IN");
        assertThat(pdf.getResponse().getStatus()).isEqualTo(200);
        assertThat(pdf.getResponse().getContentType()).isEqualTo("application/pdf");
        assertThat(pdf.getResponse().getHeader("Cache-Control")).contains("no-store");
        try (PDDocument doc = Loader.loadPDF(pdf.getResponse().getContentAsByteArray())) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains(orderPayment.get("receiptNo").asText(), "A-101", "₹5,000.00", "రసీదు");
        }
        assertThat(resident2.getRaw("/receipts/" + receiptId).getResponse().getStatus()).isEqualTo(404);
        assertThat(resident2.getRaw("/receipts/" + receiptId + "/pdf").getResponse().getStatus()).isEqualTo(404);
        assertThat(treasurer.get("/receipts?number=" + orderPayment.get("receiptNo").asText()).get("amount").asText()).isEqualTo("5000.00");

        // Receipt notification goes through the outbox, after commit, to the billing-responsible resident.
        assertThat(outbox.dispatch()).isEqualTo(1);
        OutboundMessage sent = mailbox.sent().stream().filter(m -> m.template() == OutboundMessage.TemplateKey.RECEIPT_ISSUED)
                .findFirst().orElseThrow();
        assertThat(sent.toEmail()).isEqualTo(s.resident1().getEmail());
        assertThat(sent.params().get("receiptNo")).isEqualTo(orderPayment.get("receiptNo").asText());
        assertThat(outbox.dispatch()).isZero();
    }

    @Test
    void orderValidationAndScoping() throws Exception {
        List<String> flat1 = openInvoiceIds(s.flat1().getId());
        List<String> flat2 = openInvoiceIds(s.flat2().getId());
        // neighbour's invoice: 404 for a resident
        assertThat(createOrder(resident1, flat2, "2500.00", "order-key-0002").getResponse().getStatus()).isEqualTo(404);
        // more than outstanding
        MvcResult over = createOrder(resident1, flat1, "5000.01", "order-key-0003");
        assertThat(over.getResponse().getStatus()).isEqualTo(422);
        assertThat(over.getResponse().getContentAsString()).contains("AMOUNT_EXCEEDS_OUTSTANDING");
        // mixing flats (staff)
        List<String> mixed = new ArrayList<>(flat1);
        mixed.addAll(flat2);
        assertThat(createOrder(treasurer, mixed, "100.00", "order-key-0004").getResponse().getContentAsString())
                .contains("INVOICES_DIFFERENT_FLATS");
        // missing idempotency key
        assertThat(createOrder(resident1, flat1, "100.00", null).getResponse().getStatus()).isEqualTo(400);
        // a resident cannot read another resident's order
        JsonNode order = resident1.ok(createOrder(resident1, flat1, "100.00", "order-key-0005"));
        assertThat(resident2.getRaw("/payment-orders/" + order.get("orderId").asText()).getResponse().getStatus()).isEqualTo(404);
        // other society: 404
        Fixtures.Society other = fixtures.society("ONL-B");
        BillingApi outsider = new BillingApi(mvc, json, s.id(), fixtures.login(mvc, other.admin().getEmail()));
        assertThat(outsider.getRaw("/payment-orders/" + order.get("orderId").asText()).getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void partialOnlinePaymentAllocatesOldestFirst() throws Exception {
        // The server quotes the payable total and the allocation; the browser never adds money up.
        JsonNode full = resident1.ok(resident1.post("/payment-orders/quote", Map.of("invoiceIds", openInvoiceIds(s.flat1().getId())), null));
        assertThat(full.get("payable").asText()).isEqualTo("5000.00");
        JsonNode part = resident1.ok(resident1.post("/payment-orders/quote",
                Map.of("invoiceIds", openInvoiceIds(s.flat1().getId()), "amount", "3000.00"), null));
        assertThat(part.get("allocations")).hasSize(2);
        assertThat(part.get("allocations").get(1).get("amount").asText()).isEqualTo("500.00");
        assertThat(resident2.post("/payment-orders/quote", Map.of("invoiceIds", openInvoiceIds(s.flat1().getId())), null)
                .getResponse().getStatus()).isEqualTo(404);

        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "3000.00", "order-key-0006"));
        completeCheckout(resident1, order.get("checkout").get("checkoutRef").asText(), "SUCCESS");
        JsonNode prev = invoiceFor(s.flat1().getId(), PREVIOUS);
        JsonNode cur = invoiceFor(s.flat1().getId(), CURRENT);
        assertThat(prev.get("status").asText()).isEqualTo("PAID");
        assertThat(cur.get("status").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(new BigDecimal(cur.get("outstanding").asText())).isEqualByComparingTo("2000.00");
    }

    // ------------------------------------------------------------------ webhook security

    @Test
    void tamperedSignatureBodyOrStaleTimestampIsRejectedAndNotStored() throws Exception {
        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "5000.00", "order-key-0007"));
        String ref = order.get("checkout").get("checkoutRef").asText();
        MockPaymentProvider.SignedWebhook good = mock.completeCheckout(ref, true, "UPI");

        // wrong signature
        Map<String, String> badSig = new LinkedHashMap<>(good.headers());
        badSig.put(MockPaymentProvider.SIGNATURE_HEADER, "00".repeat(32));
        assertThat(deliver(good.body(), badSig).getResponse().getStatus()).isEqualTo(401);
        // body changed after signing (amount bumped)
        byte[] tampered = new String(good.body(), StandardCharsets.UTF_8).replace("500000", "1").getBytes(StandardCharsets.UTF_8);
        MvcResult t = deliver(tampered, good.headers());
        assertThat(t.getResponse().getStatus()).isEqualTo(401);
        assertThat(t.getResponse().getContentAsString()).contains("WEBHOOK_SIGNATURE_INVALID");
        // no signature at all
        assertThat(deliver(good.body(), Map.of()).getResponse().getStatus()).isEqualTo(401);
        // replay outside the window
        MockPaymentProvider.SignedWebhook stale = mock.sign(good.body(), Instant.now().minusSeconds(3600));
        assertThat(deliver(stale.body(), stale.headers()).getResponse().getContentAsString()).contains("WEBHOOK_TIMESTAMP_OUT_OF_RANGE");
        // unknown provider
        assertThat(mvc.perform(post("/api/v1/webhooks/payments/razorpay").contentType(MediaType.APPLICATION_JSON)
                .content(good.body())).andReturn().getResponse().getStatus()).isEqualTo(404);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM webhook_events", Long.class)).isZero();
        assertThat(resident1.get("/payment-orders/" + order.get("orderId").asText()).get("status").asText()).isEqualTo("CREATED");

        // the genuine delivery still works
        assertThat(read(deliver(good.body(), good.headers()).getResponse().getContentAsString()).get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(resident1.get("/payment-orders/" + order.get("orderId").asText()).get("status").asText()).isEqualTo("PAID");
    }

    @Test
    void validlySignedEventWithWrongAmountGoesToReviewWithoutMoneyEffect() throws Exception {
        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "5000.00", "order-key-0008"));
        String ref = order.get("checkout").get("checkoutRef").asText();
        mock.completeCheckout(ref, true, "UPI"); // the real capture at the provider is 5000.00
        MockPaymentProvider.SignedWebhook lie = mock.event(PaymentProvider.ProviderEvent.PAYMENT_CAPTURED, merchantRef, Map.of(
                "orderId", ref, "paymentId", "mock_pay_forged", "amountPaise", 100, "currency", "INR"));
        deliver(lie.body(), lie.headers());
        assertThat(eventStatus()).containsExactly("NEEDS_REVIEW");
        assertThat(jdbc.queryForObject("SELECT last_error FROM webhook_events", String.class)).isEqualTo("AMOUNT_MISMATCH");

        // right amount but a payment the provider does not know: provider fetch disagrees -> review
        MockPaymentProvider.SignedWebhook forged = mock.event(PaymentProvider.ProviderEvent.PAYMENT_CAPTURED, merchantRef, Map.of(
                "orderId", ref, "paymentId", "mock_pay_forged2", "amountPaise", 500000, "currency", "INR"));
        deliver(forged.body(), forged.headers());
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isZero();
        assertThat(resident1.get("/payment-orders/" + order.get("orderId").asText()).get("status").asText()).isEqualTo("CREATED");
        assertThat(admin.get("/dashboard").get("reconciliation").get("paymentEventsNeedingReview").asLong()).isEqualTo(2);
    }

    @Test
    void eventFromAnotherSocietysMerchantCannotPayThisSocietysOrder() throws Exception {
        Fixtures.Society other = fixtures.society("ONL-C");
        BillingApi otherAdmin = new BillingApi(mvc, json, other.id(), fixtures.login(mvc, other.admin().getEmail()));
        UUID ob = otherAdmin.account("Other bank", "BANK", "0.00");
        UUID oc = otherAdmin.account("Other clearing", "CLEARING", "0.00");
        String otherMerchant = otherAdmin.ok(otherAdmin.post("/gateway-accounts", Map.of("provider", "MOCK", "clearingAccountId", oc,
                "settlementAccountId", ob), null)).get("merchantRef").asText();

        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "5000.00", "order-key-0009"));
        String ref = order.get("checkout").get("checkoutRef").asText();
        // Signed correctly, but under the other society's merchant reference.
        MockPaymentProvider.SignedWebhook cross = mock.event(PaymentProvider.ProviderEvent.PAYMENT_CAPTURED, otherMerchant, Map.of(
                "orderId", ref, "paymentId", "mock_pay_x", "amountPaise", 500000, "currency", "INR"));
        deliver(cross.body(), cross.headers());
        assertThat(jdbc.queryForObject("SELECT apartment_id FROM webhook_events", UUID.class)).isEqualTo(other.id());
        assertThat(jdbc.queryForObject("SELECT last_error FROM webhook_events", String.class)).isEqualTo("ORDER_NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payments", Long.class)).isZero();

        // Unknown merchant entirely: stored for review, tenant unresolved.
        MockPaymentProvider.SignedWebhook unknown = mock.event(PaymentProvider.ProviderEvent.PAYMENT_CAPTURED, "mock_merchant_nobody",
                Map.of("orderId", ref, "paymentId", "mock_pay_y", "amountPaise", 500000, "currency", "INR"));
        deliver(unknown.body(), unknown.headers());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM webhook_events WHERE apartment_id IS NULL AND status = 'NEEDS_REVIEW'",
                Long.class)).isEqualTo(1);
    }

    // ------------------------------------------------------------------ duplicates / ordering / concurrency

    @Test
    void duplicateAndOutOfOrderDeliveriesAreIdempotent() throws Exception {
        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "5000.00", "order-key-0010"));
        String ref = order.get("checkout").get("checkoutRef").asText();
        MockPaymentProvider.SignedWebhook failed = mock.event(PaymentProvider.ProviderEvent.PAYMENT_FAILED, merchantRef,
                Map.of("orderId", ref, "paymentId", "mock_pay_f", "reason", "BANK_DECLINED"));
        MockPaymentProvider.SignedWebhook captured = mock.completeCheckout(ref, true, "UPI");

        // failure arrives first, then the capture: the capture wins
        deliver(failed.body(), failed.headers());
        assertThat(resident1.get("/payment-orders/" + order.get("orderId").asText()).get("status").asText()).isEqualTo("FAILED");
        deliver(captured.body(), captured.headers());
        assertThat(resident1.get("/payment-orders/" + order.get("orderId").asText()).get("status").asText()).isEqualTo("PAID");

        // the same capture delivered again (same event id) and a late failure: no change
        JsonNode dup = read(deliver(captured.body(), captured.headers()).getResponse().getContentAsString());
        assertThat(dup.get("status").asText()).isEqualTo("DUPLICATE");
        MockPaymentProvider.SignedWebhook lateFail = mock.event(PaymentProvider.ProviderEvent.PAYMENT_FAILED, merchantRef,
                Map.of("orderId", ref, "paymentId", "mock_pay_g"));
        deliver(lateFail.body(), lateFail.headers());
        assertThat(resident1.get("/payment-orders/" + order.get("orderId").asText()).get("status").asText()).isEqualTo("PAID");
        // the same capture re-sent under a new event id is recognised by its payment id
        Map<String, Object> data = new LinkedHashMap<>();
        JsonNode body = read(new String(captured.body(), StandardCharsets.UTF_8)).get("data");
        body.fields().forEachRemaining(e -> data.put(e.getKey(), e.getValue().isNumber() ? e.getValue().asLong() : e.getValue().asText()));
        MockPaymentProvider.SignedWebhook resent = mock.event(PaymentProvider.ProviderEvent.PAYMENT_CAPTURED, merchantRef, data);
        deliver(resent.body(), resent.headers());

        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM receipts WHERE apartment_id = ?")).isEqualTo(1);
        assertThat(balance(clearing)).isEqualByComparingTo("5000.00");
    }

    @Test
    void concurrentDeliveriesOfTheSameCaptureRecordOnePayment() throws Exception {
        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "5000.00", "order-key-0011"));
        MockPaymentProvider.SignedWebhook captured = mock.completeCheckout(order.get("checkout").get("checkoutRef").asText(), true, "UPI");
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<WebhookService.ReceiveResult>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                results.add(pool.submit((Callable<WebhookService.ReceiveResult>) () ->
                        webhooks.receive("mock", captured.body(), captured.headers())));
            }
            long accepted = 0;
            for (Future<WebhookService.ReceiveResult> f : results) {
                if (f.get().status().equals("ACCEPTED")) {
                    accepted++;
                }
            }
            assertThat(accepted).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isEqualTo(1);
        assertThat(balance(clearing)).isEqualByComparingTo("5000.00");
    }

    @Test
    void concurrentCapturesOfOneOrderBecomeOnePaymentPlusAdvanceCredit() throws Exception {
        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "5000.00", "order-key-0012"));
        String ref = order.get("checkout").get("checkoutRef").asText();
        // The payer paid twice at the provider (e.g. two tabs).
        MockPaymentProvider.SignedWebhook a = mock.completeCheckout(ref, true, "UPI");
        MockPaymentProvider.SignedWebhook b = mock.completeCheckout(ref, true, "CARD");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> fa = pool.submit(() -> webhooks.receive("mock", a.body(), a.headers()));
            Future<?> fb = pool.submit(() -> webhooks.receive("mock", b.body(), b.headers()));
            fa.get();
            fb.get();
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ? AND status = 'CONFIRMED'")).isEqualTo(2);
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("0.00");
        assertThat(new BigDecimal(admin.get("/dashboard").get("advanceCredit").asText())).isEqualByComparingTo("5000.00");
        assertThat(balance(clearing)).isEqualByComparingTo("10000.00");
        assertThat(sum("SELECT coalesce(sum(paid_total), 0) FROM invoices WHERE apartment_id = ?")).isEqualByComparingTo("5000.00");
    }

    @Test
    void onlineCaptureRespectsAPendingManualPaymentOnTheSameInvoices() throws Exception {
        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "2500.00", "order-key-0013"));
        // Meanwhile the treasurer records (not yet confirmed) a cash payment for the older invoice.
        UUID cash = admin.account("Cash box", "CASH", "0.00");
        JsonNode manual = treasurer.ok(treasurer.post("/payments/manual", Map.of("flatId", s.flat1().getId(), "amount", "2500.00",
                "method", "CASH", "evidenceNote", "Receipt book 12", "paidOn", LocalDate.now(ZoneId.of("Asia/Kolkata")).toString(),
                "accountId", cash, "confirmNow", false), "manual-0013"));
        completeCheckout(resident1, order.get("checkout").get("checkoutRef").asText(), "SUCCESS");
        // online money went to the newer invoice; the pending manual payment can still be confirmed
        assertThat(invoiceFor(s.flat1().getId(), CURRENT).get("status").asText()).isEqualTo("PAID");
        treasurer.confirm(manual.get("id").asText());
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("0.00");
    }

    // ------------------------------------------------------------------ refunds / chargebacks

    @Test
    void partialThenFullRefundReopensInvoicesAndMarksTheReceipt() throws Exception {
        String paymentId = paidOnline(s.flat1().getId(), "5000.00", "order-key-0014");

        // treasurer and residents may not refund
        assertThat(treasurer.post("/payments/" + paymentId + "/refunds", Map.of("amount", "1.00", "reason", "x"), "refund-key-001")
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(resident1.post("/payments/" + paymentId + "/refunds", Map.of("amount", "1.00", "reason", "x"), "refund-key-001")
                .getResponse().getStatus()).isEqualTo(403);

        JsonNode r1 = admin.ok(admin.post("/payments/" + paymentId + "/refunds", Map.of("amount", "1000.00", "reason", "Double billed"),
                "refund-key-002"));
        assertThat(r1.get("status").asText()).isEqualTo("PROCESSED"); // mock confirms via its webhook
        // retrying the same request does not refund twice
        JsonNode again = admin.ok(admin.post("/payments/" + paymentId + "/refunds", Map.of("amount", "1000.00", "reason", "Double billed"),
                "refund-key-002"));
        assertThat(again.get("id").asText()).isEqualTo(r1.get("id").asText());

        JsonNode p = admin.get("/payments/" + paymentId);
        assertThat(p.get("status").asText()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(p.get("refundedAmount").asText()).isEqualTo("1000.00");
        assertThat(p.get("receipt").get("status").asText()).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("1000.00");
        // newest invoice reopened first
        assertThat(invoiceFor(s.flat1().getId(), CURRENT).get("status").asText()).isEqualTo("PARTIALLY_PAID");
        assertThat(invoiceFor(s.flat1().getId(), PREVIOUS).get("status").asText()).isEqualTo("PAID");
        assertThat(balance(clearing)).isEqualByComparingTo("4000.00");

        MvcResult tooMuch = admin.post("/payments/" + paymentId + "/refunds", Map.of("amount", "4000.01", "reason", "x"), "refund-key-003");
        assertThat(tooMuch.getResponse().getStatus()).isEqualTo(422);
        assertThat(tooMuch.getResponse().getContentAsString()).contains("REFUND_EXCEEDS_REFUNDABLE");

        admin.ok(admin.post("/payments/" + paymentId + "/refunds", Map.of("amount", "4000.00", "reason", "Moved out"), "refund-key-004"));
        p = admin.get("/payments/" + paymentId);
        assertThat(p.get("status").asText()).isEqualTo("REFUNDED");
        assertThat(p.get("receipt").get("status").asText()).isEqualTo("REVERSED");
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("5000.00");
        assertThat(balance(clearing)).isEqualByComparingTo("0.00");
        assertThat(admin.get("/payments/" + paymentId + "/reversals")).hasSize(2);
        try (PDDocument doc = Loader.loadPDF(admin.getRaw("/receipts/" + p.get("receipt").get("id").asText() + "/pdf?locale=en-IN")
                .getResponse().getContentAsByteArray())) {
            assertThat(new PDFTextStripper().getText(doc)).contains("REVERSED");
        }
        // manual reversal is not the way for online money
        assertThat(admin.post("/payments/" + paymentId + "/reversals", Map.of("reason", "x"), null).getResponse().getContentAsString())
                .contains("ONLINE_PAYMENT_USE_REFUND");
    }

    @Test
    void refundOfAdvanceCreditComesFromCreditFirst() throws Exception {
        String first = paidOnline(s.flat1().getId(), "5000.00", "order-key-0015");
        // second capture of an already-paid order is pure credit; refund it
        JsonNode order = admin.get("/payments/" + first);
        String orderId = order.get("orderId").asText();
        String ref = jdbc.queryForObject("SELECT external_order_id FROM payment_orders WHERE id = ?", String.class, UUID.fromString(orderId));
        MockPaymentProvider.SignedWebhook second = mock.completeCheckout(ref, true, "UPI");
        deliver(second.body(), second.headers());
        String secondId = jdbc.queryForObject("SELECT id FROM payments WHERE apartment_id = ? AND id <> ?", UUID.class, s.id(),
                UUID.fromString(first)).toString();
        admin.ok(admin.post("/payments/" + secondId + "/refunds", Map.of("amount", "5000.00", "reason", "Paid twice"), "refund-key-005"));
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("0.00");
        assertThat(new BigDecimal(admin.get("/dashboard").get("advanceCredit").asText())).isEqualByComparingTo("0.00");
    }

    @Test
    void chargebackReversesThePaymentOnce() throws Exception {
        String paymentId = paidOnline(s.flat1().getId(), "5000.00", "order-key-0016");
        JsonNode first = admin.ok(admin.post("/mock-gateway/payments/" + paymentId + "/chargeback", null, null));
        assertThat(first.get("status").asText()).isEqualTo("ACCEPTED");
        JsonNode p = admin.get("/payments/" + paymentId);
        assertThat(p.get("status").asText()).isEqualTo("REVERSED");
        assertThat(p.get("receipt").get("status").asText()).isEqualTo("REVERSED");
        assertThat(outstanding(s.flat1().getId())).isEqualByComparingTo("5000.00");
        assertThat(count("SELECT count(*) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'CHARGEBACK'")).isEqualTo(1);
    }

    @Test
    void refundEventBeforeTheRefundIsKnownIsRetriedThenDeadLettered() throws Exception {
        paidOnline(s.flat1().getId(), "5000.00", "order-key-0017");
        MockPaymentProvider.SignedWebhook early = mock.event(PaymentProvider.ProviderEvent.REFUND_PROCESSED, merchantRef,
                Map.of("refundId", "mock_rfnd_unknown", "paymentId", "x", "amountPaise", 100));
        deliver(early.body(), early.headers());
        assertThat(jdbc.queryForObject("SELECT status FROM webhook_events WHERE event_type = 'refund.processed'", String.class))
                .isEqualTo("RETRY");
        for (int i = 0; i < 10; i++) {
            jdbc.update("UPDATE webhook_events SET next_attempt_at = now() - interval '1 second' WHERE status = 'RETRY'");
            jobs.retryDueEvents();
        }
        JsonNode events = admin.get("/payment-events?status=DEAD");
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("lastError").asText()).isEqualTo("REFUND_NOT_YET_KNOWN");
        assertThat(events.get(0).get("attempts").asInt()).isEqualTo(8);
        assertThat(admin.get("/dashboard").get("reconciliation").get("paymentEventsNeedingReview").asLong()).isEqualTo(1);
        // a resident cannot see provider events
        assertThat(resident1.getRaw("/payment-events").getResponse().getStatus()).isEqualTo(403);
    }

    // ------------------------------------------------------------------ settlements

    @Test
    void settlementReconcilesGrossLessFeesAndRefundsAndMovesNetToBank() throws Exception {
        String p1 = paidOnline(s.flat1().getId(), "5000.00", "order-key-0018");
        paidOnline(s.flat2().getId(), "2500.00", "order-key-0019");
        admin.ok(admin.post("/payments/" + p1 + "/refunds", Map.of("amount", "500.00", "reason", "Overcharge"), "refund-key-006"));
        assertThat(balance(clearing)).isEqualByComparingTo("7000.00");

        // fee 2% of 7,500 = 150.00; net = 7,500 - 150 - 500 = 6,850.00
        JsonNode r = admin.ok(admin.post("/mock-gateway/settle", Map.of("feeBasisPoints", 200), null));
        assertThat(r.get("status").asText()).isEqualTo("ACCEPTED");
        JsonNode settlements = treasurer.get("/settlements");
        assertThat(settlements.get("totalElements").asLong()).isEqualTo(1);
        JsonNode st = settlements.get("items").get(0);
        assertThat(st.get("status").asText()).isEqualTo("RECORDED");
        assertThat(st.get("gross").asText()).isEqualTo("7500.00");
        assertThat(st.get("fees").asText()).isEqualTo("150.00");
        assertThat(st.get("refunds").asText()).isEqualTo("500.00");
        assertThat(st.get("net").asText()).isEqualTo("6850.00");
        assertThat(st.get("items")).hasSize(3);
        assertThat(balance(clearing)).isEqualByComparingTo("0.00");
        assertThat(balance(bank)).isEqualByComparingTo("7850.00");
        // receipts counted once (on capture); the payout is an internal movement, the fee an expense
        assertThat(sum("SELECT coalesce(sum(amount), 0) FROM cashbook_entries WHERE apartment_id = ? AND event_kind = 'GATEWAY_FEE'"))
                .isEqualByComparingTo("-150.00");
        assertThat(new BigDecimal(admin.get("/dashboard").get("receiptsInPeriod").asText())).isEqualByComparingTo("7000.00");

        // nothing left to settle: an empty settlement records nothing new
        admin.ok(admin.post("/mock-gateway/settle", Map.of("feeBasisPoints", 200), null));
        assertThat(balance(bank)).isEqualByComparingTo("7850.00");
    }

    @Test
    void settlementThatDoesNotAddUpIsKeptAsDiscrepancyWithoutMovingMoney() throws Exception {
        String p1 = paidOnline(s.flat1().getId(), "5000.00", "order-key-0020");
        String ext = jdbc.queryForObject("SELECT external_payment_id FROM payments WHERE id = ?", String.class, UUID.fromString(p1));
        mock.putSettlement(new PaymentProvider.ProviderSettlement("mock_setl_bad", merchantRef, 500000, 10000, 0, 495000,
                LocalDate.now(ZoneId.of("Asia/Kolkata")),
                List.of(new PaymentProvider.SettlementLine("PAYMENT", ext, 500000))));
        MockPaymentProvider.SignedWebhook hook = mock.event(PaymentProvider.ProviderEvent.SETTLEMENT_PROCESSED, merchantRef,
                Map.of("settlementId", "mock_setl_bad"));
        deliver(hook.body(), hook.headers());
        JsonNode st = admin.get("/settlements").get("items").get(0);
        assertThat(st.get("status").asText()).isEqualTo("DISCREPANCY");
        assertThat(st.get("issues").toString()).contains("NET_NOT_EQUAL_GROSS_LESS_FEES_AND_REFUNDS");
        assertThat(balance(clearing)).isEqualByComparingTo("5000.00");
        assertThat(balance(bank)).isEqualByComparingTo("1000.00");
        assertThat(admin.get("/dashboard").get("reconciliation").get("settlementDiscrepancies").asLong()).isEqualTo(1);

        // a settlement claiming a payment the society never received
        mock.putSettlement(new PaymentProvider.ProviderSettlement("mock_setl_ghost", merchantRef, 100, 0, 0, 100,
                LocalDate.now(ZoneId.of("Asia/Kolkata")), List.of(new PaymentProvider.SettlementLine("PAYMENT", "mock_pay_ghost", 100))));
        MockPaymentProvider.SignedWebhook ghost = mock.event(PaymentProvider.ProviderEvent.SETTLEMENT_PROCESSED, merchantRef,
                Map.of("settlementId", "mock_setl_ghost"));
        deliver(ghost.body(), ghost.headers());
        assertThat(admin.get("/settlements").toString()).contains("UNKNOWN_PAYMENT:mock_pay_ghost");
        assertThat(balance(bank)).isEqualByComparingTo("1000.00");
    }

    // ------------------------------------------------------------------ recovery

    @Test
    void missedWebhookIsRecoveredByServerSideOrderCheck() throws Exception {
        JsonNode order = resident1.ok(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "5000.00", "order-key-0021"));
        UUID orderId = UUID.fromString(order.get("orderId").asText());
        mock.completeCheckout(order.get("checkout").get("checkoutRef").asText(), true, "UPI"); // webhook lost
        assertThat(resident1.get("/payment-orders/" + orderId).get("status").asText()).isEqualTo("CREATED");

        jobs.reconcileOrder(s.id(), orderId, Instant.now());
        assertThat(resident1.get("/payment-orders/" + orderId).get("status").asText()).isEqualTo("PAID");
        assertThat(jdbc.queryForObject("SELECT source FROM webhook_events", String.class)).isEqualTo("RECONCILIATION");
        // running again changes nothing
        jobs.reconcileOrder(s.id(), orderId, Instant.now());
        assertThat(count("SELECT count(*) FROM payments WHERE apartment_id = ?")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ manual payments get receipts too

    @Test
    void manualConfirmationIssuesReceiptAndReversalMarksIt() throws Exception {
        JsonNode p = treasurer.record(s.flat2().getId(), "2500.00", "UPI", "UPI-REF-9001", bank, true);
        assertThat(p.get("receipt").get("receiptNo").asText()).startsWith("RCP-");
        JsonNode reversed = admin.ok(admin.post("/payments/" + p.get("id").asText() + "/reversals", Map.of("reason", "Wrong flat"), null));
        assertThat(reversed.get("receipt").get("status").asText()).isEqualTo("REVERSED");
        assertThat(count("SELECT count(*) FROM payment_reversals WHERE apartment_id = ? AND type = 'MANUAL_REVERSAL'")).isEqualTo(1);
        // resident2 can download their own receipt
        assertThat(resident2.getRaw("/receipts/" + p.get("receipt").get("id").asText() + "/pdf").getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void gatewayLinkIsAdminOnlyAndOnlyTheMockProviderCanBeLinked() throws Exception {
        assertThat(treasurer.post("/gateway-accounts", Map.of("provider", "MOCK", "clearingAccountId", clearing,
                "settlementAccountId", bank), null).getResponse().getStatus()).isEqualTo(403);
        assertThat(admin.post("/gateway-accounts", Map.of("provider", "RAZORPAY", "clearingAccountId", clearing,
                "settlementAccountId", bank), null).getResponse().getContentAsString()).contains("PROVIDER_NOT_APPROVED");
        assertThat(admin.post("/gateway-accounts", Map.of("provider", "MOCK", "clearingAccountId", clearing,
                "settlementAccountId", bank), null).getResponse().getContentAsString()).contains("GATEWAY_ALREADY_ACTIVE");
        // suspension disables online payments
        String id = admin.get("/gateway-accounts").get(0).get("id").asText();
        admin.ok(admin.post("/gateway-accounts/" + id + "/suspend", null, null));
        assertThat(resident1.get("/online-payments/availability").get("onlinePaymentsEnabled").asBoolean()).isFalse();
        assertThat(createOrder(resident1, openInvoiceIds(s.flat1().getId()), "100.00", "order-key-0022").getResponse()
                .getContentAsString()).contains("ONLINE_PAYMENTS_NOT_ENABLED");
    }

    // ------------------------------------------------------------------ helpers

    private String paidOnline(UUID flatId, String amount, String key) throws Exception {
        BillingApi payer = flatId.equals(s.flat1().getId()) ? resident1 : resident2;
        JsonNode order = payer.ok(createOrder(payer, openInvoiceIds(flatId), amount, key));
        completeCheckout(payer, order.get("checkout").get("checkoutRef").asText(), "SUCCESS");
        return payer.get("/payment-orders/" + order.get("orderId").asText()).get("payments").get(0).get("paymentId").asText();
    }

    private MvcResult createOrder(BillingApi api, List<String> invoiceIds, String amount, String key) throws Exception {
        return api.post("/payment-orders", Map.of("invoiceIds", invoiceIds, "amount", amount), key);
    }

    private JsonNode completeCheckout(BillingApi api, String checkoutRef, String outcome) throws Exception {
        return api.ok(api.post("/mock-gateway/checkout/" + checkoutRef + "/complete", Map.of("outcome", outcome), null));
    }

    private MvcResult deliver(byte[] body, Map<String, String> headers) throws Exception {
        var rb = post("/api/v1/webhooks/payments/mock").contentType(MediaType.APPLICATION_JSON).content(body);
        headers.forEach(rb::header);
        return mvc.perform(rb).andReturn();
    }

    private List<String> openInvoiceIds(UUID flatId) throws Exception {
        List<String> ids = new ArrayList<>();
        for (JsonNode i : admin.get("/invoices?flatId=" + flatId + "&size=50").get("items")) {
            if (new BigDecimal(i.get("outstanding").asText()).signum() > 0) {
                ids.add(i.get("id").asText());
            }
        }
        return ids;
    }

    private BigDecimal outstanding(UUID flatId) {
        return jdbc.queryForObject("SELECT coalesce(sum(total + adjustments_total - paid_total), 0) FROM invoices WHERE apartment_id = ? AND flat_id = ?",
                BigDecimal.class, s.id(), flatId);
    }

    private JsonNode invoiceFor(UUID flatId, LocalDate period) throws Exception {
        JsonNode page = admin.get("/invoices?type=MAINTENANCE&flatId=" + flatId + "&period=" + period);
        return page.get("items").get(0);
    }

    private BigDecimal balance(UUID accountId) throws Exception {
        for (JsonNode a : admin.get("/accounts")) {
            if (a.get("id").asText().equals(accountId.toString())) {
                return new BigDecimal(a.get("balance").asText());
            }
        }
        throw new AssertionError("account not listed");
    }

    private List<String> eventStatus() {
        return jdbc.queryForList("SELECT status FROM webhook_events ORDER BY received_at", String.class);
    }

    private long count(String sql) {
        return jdbc.queryForObject(sql, Long.class, s.id());
    }

    private BigDecimal sum(String sql) {
        BigDecimal v = jdbc.queryForObject(sql, BigDecimal.class, s.id());
        return v == null ? BigDecimal.ZERO : v;
    }

    @SuppressWarnings("unused")
    private MvcResult rawGet(String path, String token) throws Exception {
        return mvc.perform(get(path).header("Authorization", "Bearer " + token)).andReturn();
    }
}
