package com.mananivaas.payments;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.provider.PaymentProviders;
import com.mananivaas.payments.webhook.PaymentJobs;
import com.mananivaas.payments.webhook.WebhookService;
import com.mananivaas.tenancy.FlatScope;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;

/**
 * Two server-side triggers that never trust the browser or the caller with money:
 * <ul>
 *   <li>Checkout return: the provider's checkout signature is verified, then the server fetches the order's
 *       payments from the provider and records captures through the normal event pipeline. The order page
 *       still shows "waiting for confirmation" until that has happened (spec §7).</li>
 *   <li>Settlement import: staff name a provider settlement id; the server fetches and validates it exactly
 *       as for a settlement webhook (used where the provider's settlement webhook payload is not documented).</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class CheckoutReturnController {

    public record CheckoutReturn(@NotBlank @Size(max = 100) String paymentId, @NotBlank @Size(max = 200) String signature) {
    }

    public record SettlementImport(@NotBlank @Size(max = 100) String externalSettlementId) {
    }

    private final PaymentOrderRepository orders;
    private final GatewayAccountRepository gateways;
    private final PaymentProviders providers;
    private final PaymentJobs jobs;
    private final WebhookService webhooks;
    private final PaymentOrderService orderService;
    private final TenantAccess access;
    private final FlatScope flatScope;
    private final Clock clock;

    public CheckoutReturnController(PaymentOrderRepository orders, GatewayAccountRepository gateways, PaymentProviders providers,
                                    PaymentJobs jobs, WebhookService webhooks, PaymentOrderService orderService, TenantAccess access,
                                    FlatScope flatScope, Clock clock) {
        this.orders = orders;
        this.gateways = gateways;
        this.providers = providers;
        this.jobs = jobs;
        this.webhooks = webhooks;
        this.orderService = orderService;
        this.access = access;
        this.flatScope = flatScope;
        this.clock = clock;
    }

    @Operation(summary = "Report return from provider checkout",
            description = "Verifies the checkout signature, then fetches the payments from the provider; the browser result "
                    + "alone never marks money received. Residents: own flats only.",
            tags = "Online payments")
    @ApiPermission(Permission.PAYMENT_ORDER_CREATE)
    @PostMapping("/payment-orders/{orderId}/checkout-return")
    public PaymentOrderService.OrderView checkoutReturn(@PathVariable UUID apartmentId, @PathVariable UUID orderId,
                                                        @Valid @RequestBody CheckoutReturn req) {
        TenantPrincipal p = access.require(apartmentId, Permission.PAYMENT_ORDER_CREATE);
        PaymentOrder order = orders.findByApartmentIdAndId(apartmentId, orderId).orElseThrow(() -> ApiException.notFound("PAYMENT_ORDER_NOT_FOUND"));
        flatScope.requireVisible(p, order.getFlatId(), "PAYMENT_ORDER_NOT_FOUND");
        GatewayAccount ga = gateways.findByApartmentIdAndId(apartmentId, order.getGatewayAccountId()).orElseThrow();
        PaymentProvider provider = providers.require(order.getProvider());
        if (order.getExternalOrderId() == null
                || !provider.verifyCheckoutReturn(ga.getMerchantRef(), order.getExternalOrderId(), req.paymentId().trim(), req.signature().trim())) {
            throw ApiException.unprocessable("CHECKOUT_SIGNATURE_INVALID", "The payment confirmation could not be verified");
        }
        jobs.reconcileOrder(apartmentId, orderId, clock.instant()); // server-side fetch; records verified captures only
        return orderService.get(apartmentId, orderId);
    }

    @Operation(summary = "Import a provider settlement by id",
            description = "Fetched from the provider and validated exactly like a settlement webhook.",
            tags = "Settlements")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/settlements/import")
    public WebhookService.ReceiveResult importSettlement(@PathVariable UUID apartmentId, @Valid @RequestBody SettlementImport req) {
        access.require(apartmentId, Permission.RECONCILE);
        GatewayAccount ga = gateways.findByApartmentIdOrderByCreatedAt(apartmentId).stream()
                .filter(g -> g.getStatus() == GatewayAccount.Status.ACTIVE).findFirst()
                .orElseThrow(() -> ApiException.unprocessable("ONLINE_PAYMENTS_NOT_ENABLED", "No active provider link"));
        String id = req.externalSettlementId().trim();
        Map<String, String> data = new LinkedHashMap<>();
        data.put("settlementId", id);
        PaymentProvider.ProviderEvent ev = new PaymentProvider.ProviderEvent("settlement-import:" + id,
                PaymentProvider.ProviderEvent.SETTLEMENT_PROCESSED, ga.getMerchantRef(), Instant.now(clock), Map.copyOf(data));
        return webhooks.store(ga.getProvider(), ev, com.mananivaas.common.util.Tokens.sha256(ev.toString()), WebhookService.Source.RECONCILIATION)
                .map(eventId -> {
                    webhooks.process(eventId);
                    return new WebhookService.ReceiveResult("ACCEPTED", eventId);
                })
                .orElse(new WebhookService.ReceiveResult("DUPLICATE", null));
    }
}
