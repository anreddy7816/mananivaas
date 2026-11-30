package com.mananivaas.payments.provider;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.payments.GatewayAccount;
import com.mananivaas.payments.GatewayAccountRepository;
import com.mananivaas.payments.Payment;
import com.mananivaas.payments.PaymentRepository;
import com.mananivaas.payments.webhook.WebhookService;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Simulates the mock gateway's side for local development and E2E tests: the hosted checkout page's
 * outcome, settlements and disputes. Exists only when {@code app.payments.mock.enabled=true}. Every
 * outcome reaches the application exclusively through a signed webhook, exactly like a real gateway;
 * nothing here writes payments directly.
 */
@Tag(name = "Mock gateway")
@RestController
@ConditionalOnProperty(prefix = "app.payments.mock", name = "enabled", havingValue = "true")
public class MockGatewayController {

    public enum Outcome { SUCCESS, FAILURE }

    public record CompleteRequest(@NotNull Outcome outcome, String method) {
    }

    public record CheckoutInfo(String checkoutRef, BigDecimal amount, String currency, boolean expired) {
    }

    public record SettleRequest(@Min(0) @Max(1000) Integer feeBasisPoints, LocalDate settledOn) {
    }

    private final MockPaymentProvider mock;
    private final WebhookService webhooks;
    private final GatewayAccountRepository gateways;
    private final PaymentRepository payments;
    private final TenantAccess access;

    public MockGatewayController(MockPaymentProvider mock, WebhookService webhooks, GatewayAccountRepository gateways,
                                 PaymentRepository payments, TenantAccess access) {
        this.mock = mock;
        this.webhooks = webhooks;
        this.gateways = gateways;
        this.payments = payments;
        this.access = access;
    }

    @Operation(summary = "Get a mock checkout")
    @ApiPermission(Permission.PAYMENT_ORDER_CREATE)
    @GetMapping("/api/v1/apartments/{apartmentId}/mock-gateway/checkout/{checkoutRef}")
    public CheckoutInfo checkout(@PathVariable UUID apartmentId, @PathVariable String checkoutRef) {
        access.require(apartmentId, Permission.PAYMENT_ORDER_CREATE);
        requireOwnMerchant(apartmentId, checkoutRef);
        MockPaymentProvider.CheckoutView v = mock.checkout(checkoutRef);
        return new CheckoutInfo(v.externalOrderId(), BigDecimal.valueOf(v.amountPaise()).movePointLeft(2).setScale(2), "INR", v.expired());
    }

    /** The payer finishing (or abandoning) hosted checkout. The result is delivered as a signed webhook. */
    @Operation(summary = "Finish a mock checkout",
            description = "The outcome is delivered as a signed webhook.")
    @ApiPermission(Permission.PAYMENT_ORDER_CREATE)
    @PostMapping("/api/v1/apartments/{apartmentId}/mock-gateway/checkout/{checkoutRef}/complete")
    public WebhookService.ReceiveResult complete(@PathVariable UUID apartmentId, @PathVariable String checkoutRef,
                                                 @jakarta.validation.Valid @RequestBody CompleteRequest req) {
        access.require(apartmentId, Permission.PAYMENT_ORDER_CREATE);
        requireOwnMerchant(apartmentId, checkoutRef);
        if (mock.checkout(checkoutRef).expired()) {
            throw ApiException.unprocessable("CHECKOUT_EXPIRED", "This checkout has expired");
        }
        MockPaymentProvider.SignedWebhook hook = mock.completeCheckout(checkoutRef, req.outcome() == Outcome.SUCCESS, req.method());
        return webhooks.receive(mock.code(), hook.body(), hook.headers());
    }

    @Operation(summary = "Simulate a settlement",
            description = "`feeBasisPoints` defaults to 200.")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/api/v1/apartments/{apartmentId}/mock-gateway/settle")
    public WebhookService.ReceiveResult settle(@PathVariable UUID apartmentId, @jakarta.validation.Valid @RequestBody SettleRequest req) {
        access.require(apartmentId, Permission.RECONCILE);
        GatewayAccount ga = gateways.findByApartmentIdAndProviderAndStatus(apartmentId, MockPaymentProvider.CODE, GatewayAccount.Status.ACTIVE)
                .orElseThrow(() -> ApiException.unprocessable("ONLINE_PAYMENTS_NOT_ENABLED", "No active mock gateway link"));
        MockPaymentProvider.SignedWebhook hook = mock.settle(ga.getMerchantRef(),
                req.feeBasisPoints() == null ? 200 : req.feeBasisPoints(), req.settledOn());
        return webhooks.receive(mock.code(), hook.body(), hook.headers());
    }

    @Operation(summary = "Simulate a chargeback")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/api/v1/apartments/{apartmentId}/mock-gateway/payments/{paymentId}/chargeback")
    public WebhookService.ReceiveResult chargeback(@PathVariable UUID apartmentId, @PathVariable UUID paymentId) {
        access.require(apartmentId, Permission.RECONCILE);
        Payment p = payments.findByApartmentIdAndId(apartmentId, paymentId)
                .filter(x -> MockPaymentProvider.CODE.equals(x.getProvider()))
                .orElseThrow(() -> ApiException.notFound("PAYMENT_NOT_FOUND"));
        MockPaymentProvider.SignedWebhook hook = mock.chargeback(p.getExternalPaymentId());
        return webhooks.receive(mock.code(), hook.body(), hook.headers());
    }

    private void requireOwnMerchant(UUID apartmentId, String checkoutRef) {
        String merchant = mock.merchantOf(checkoutRef);
        boolean own = merchant != null && gateways.resolveMerchant(MockPaymentProvider.CODE, merchant)
                .map(g -> g.getApartmentId().equals(apartmentId)).orElse(false);
        if (!own) {
            throw ApiException.notFound("CHECKOUT_NOT_FOUND");
        }
    }
}
