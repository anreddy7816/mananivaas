package com.mananivaas.payments.provider;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Port to a payment gateway (ADR-0006, spec §7). Only {@link MockPaymentProvider} exists: no real
 * provider contract is invented. A real adapter is written from the provider's official documentation
 * after the owner approves the provider and society-level KYC / direct settlement is verified.
 *
 * <p>All amounts cross this boundary as integer paise. Implementations must be safe to call outside a
 * database transaction and must deduplicate {@link #createOrder} by {@code receiptRef}.
 */
public interface PaymentProvider {

    /** Stable code stored in the database, e.g. {@code MOCK}. */
    String code();

    CreatedOrder createOrder(OrderRequest request);

    /**
     * Verifies the raw body signature, timestamp/replay window and parses the event. Never trusts any
     * field before the signature is verified.
     *
     * @throws WebhookVerificationException if the signature, timestamp or format is invalid
     */
    ProviderEvent verifyWebhook(byte[] rawBody, Map<String, String> headers);

    /** Server-side source of truth for a payment; used to double-check webhook claims. */
    ProviderPayment fetchPayment(String merchantRef, String externalPaymentId);

    /** Order state with any captured payments; used to recover missed or delayed webhooks. */
    ProviderOrder fetchOrder(String merchantRef, String externalOrderId);

    ProviderSettlement fetchSettlement(String merchantRef, String externalSettlementId);

    /** @throws UnsupportedOperationException if the provider cannot refund through the API */
    RefundResult refund(String merchantRef, String externalPaymentId, long amountPaise, String idempotencyKey);

    /** Public values the browser needs to open hosted checkout (never secrets). */
    default Map<String, String> checkoutFields(String merchantRef, String externalOrderId, long amountPaise) {
        return Map.of("provider", code(), "checkoutRef", externalOrderId);
    }

    /** Whether credentials for this merchant are configured, so a society can be linked to it. */
    default boolean supportsMerchant(String merchantRef) {
        return true;
    }

    /** Real providers need the platform to verify society KYC and direct settlement before activation (spec §7). */
    default boolean requiresVerification() {
        return false;
    }

    /**
     * Verifies the signature the provider's checkout returns to the browser. A valid signature only
     * triggers a server-side fetch; it never marks anything paid by itself.
     */
    default boolean verifyCheckoutReturn(String merchantRef, String externalOrderId, String externalPaymentId, String signature) {
        return false;
    }

    // ------------------------------------------------------------------ boundary models

    /** {@code receiptRef} is our order id; providers use it to deduplicate retries. */
    record OrderRequest(String merchantRef, String receiptRef, long amountPaise, String currency, Instant expiresAt) {
    }

    /** {@code checkout} holds provider-specific fields the browser needs for hosted checkout. */
    record CreatedOrder(String externalOrderId, Map<String, String> checkout) {
    }

    enum PaymentState { CREATED, CAPTURED, FAILED }

    record ProviderPayment(String externalPaymentId, String externalOrderId, String merchantRef, long amountPaise,
                           String currency, PaymentState state, String method) {
    }

    enum OrderState { CREATED, PAID, EXPIRED }

    record ProviderOrder(String externalOrderId, String merchantRef, long amountPaise, OrderState state,
                         List<ProviderPayment> payments) {
    }

    record SettlementLine(String kind, String externalId, long amountPaise) {
        public static final String PAYMENT = "PAYMENT";
        public static final String REFUND = "REFUND";
    }

    record ProviderSettlement(String externalSettlementId, String merchantRef, long grossPaise, long feesPaise,
                              long refundsPaise, long netPaise, LocalDate settledOn, List<SettlementLine> lines) {
    }

    enum RefundState { PENDING, PROCESSED, FAILED }

    record RefundResult(String externalRefundId, RefundState state) {
    }

    /**
     * A verified event. {@code type} is normalized to one of the constants below; {@code data}
     * keys are provider-neutral ({@code orderId}, {@code paymentId}, {@code refundId},
     * {@code settlementId}, {@code amountPaise}, {@code currency}, {@code reason}).
     */
    record ProviderEvent(String externalEventId, String type, String merchantRef, Instant occurredAt,
                         Map<String, String> data) {
        public static final String PAYMENT_CAPTURED = "payment.captured";
        public static final String PAYMENT_FAILED = "payment.failed";
        public static final String REFUND_PROCESSED = "refund.processed";
        public static final String REFUND_FAILED = "refund.failed";
        public static final String CHARGEBACK = "payment.chargeback";
        public static final String SETTLEMENT_PROCESSED = "settlement.processed";
    }
}
