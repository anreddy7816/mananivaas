package com.mananivaas.payments;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import com.mananivaas.billing.BillingController;
import com.mananivaas.common.web.PageResponse;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;

/** M3 tenant endpoints: gateway link, payment orders, refunds, settlements. */
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class OnlinePaymentController {
    private final GatewayAccountService gateways;
    private final PaymentOrderService orders;
    private final RefundService refunds;
    private final SettlementService settlements;

    public OnlinePaymentController(GatewayAccountService gateways, PaymentOrderService orders, RefundService refunds,
                                   SettlementService settlements) {
        this.gateways = gateways;
        this.orders = orders;
        this.refunds = refunds;
        this.settlements = settlements;
    }

    // ---- gateway link
    @Operation(summary = "List provider links", tags = "Online payments")
    @ApiPermission(Permission.RECONCILE)
    @GetMapping("/gateway-accounts")
    public List<GatewayAccountService.GatewayAccountView> gatewayAccounts(@PathVariable UUID apartmentId) {
        return gateways.list(apartmentId);
    }

    @Operation(summary = "Link a provider merchant account",
            description = "Links to real providers need platform verification before use.",
            tags = "Online payments")
    @ApiPermission(Permission.GATEWAY_CONFIGURE)
    @PostMapping("/gateway-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public GatewayAccountService.GatewayAccountView linkGateway(@PathVariable UUID apartmentId,
                                                                @Valid @RequestBody GatewayAccountService.CreateRequest req) {
        return gateways.create(apartmentId, req);
    }

    @Operation(summary = "Suspend a provider link", tags = "Online payments")
    @ApiPermission(Permission.GATEWAY_CONFIGURE)
    @PostMapping("/gateway-accounts/{id}/suspend")
    public GatewayAccountService.GatewayAccountView suspendGateway(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return gateways.suspend(apartmentId, id);
    }

    @Operation(summary = "Check whether online payment is available", tags = "Online payments")
    @ApiPermission(Permission.BILLING_READ_OWN)
    @GetMapping("/online-payments/availability")
    public GatewayAccountService.Availability availability(@PathVariable UUID apartmentId) {
        return gateways.availability(apartmentId);
    }

    // ---- payment orders
    @Operation(summary = "Create a payment order",
            description = "The order is paid only by a verified provider event. Residents: own flats only.",
            tags = "Online payments")
    @ApiPermission(Permission.PAYMENT_ORDER_CREATE)
    @PostMapping("/payment-orders")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentOrderService.OrderView createOrder(@PathVariable UUID apartmentId,
                                                     @Valid @RequestBody PaymentOrderService.CreateOrderRequest req,
                                                     @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return orders.create(apartmentId, req, key);
    }

    @Operation(summary = "Quote a payment order",
            description = "Calculates the payable amount and allocation without creating an order.",
            tags = "Online payments")
    @ApiPermission(Permission.PAYMENT_ORDER_CREATE)
    @PostMapping("/payment-orders/quote")
    public PaymentOrderService.Quote quote(@PathVariable UUID apartmentId, @Valid @RequestBody PaymentOrderService.QuoteRequest req) {
        return orders.quote(apartmentId, req);
    }

    @Operation(summary = "Get a payment order",
            description = "Residents: own flats only.",
            tags = "Online payments")
    @ApiPermission(Permission.BILLING_READ_OWN)
    @GetMapping("/payment-orders/{orderId}")
    public PaymentOrderService.OrderView order(@PathVariable UUID apartmentId, @PathVariable UUID orderId) {
        return orders.get(apartmentId, orderId);
    }

    @Operation(summary = "List payment orders",
            description = "Residents see their own flats only. Newest first.",
            tags = "Online payments")
    @ApiPermission(Permission.BILLING_READ_OWN)
    @GetMapping("/payment-orders")
    public PageResponse<PaymentOrderService.OrderView> orders(@PathVariable UUID apartmentId,
                                                              @RequestParam(required = false) UUID flatId,
                                                              @RequestParam(required = false) Integer page,
                                                              @RequestParam(required = false) Integer size) {
        return orders.list(apartmentId, flatId, page, size);
    }

    // ---- refunds
    @Operation(summary = "Refund an online payment",
            description = "Accepted for processing with the provider.",
            tags = "Online payments")
    @ApiPermission(Permission.PAYMENT_REFUND)
    @PostMapping("/payments/{paymentId}/refunds")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RefundService.ReversalView refund(@PathVariable UUID apartmentId, @PathVariable UUID paymentId,
                                             @Valid @RequestBody RefundService.RefundRequest req,
                                             @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return refunds.refund(apartmentId, paymentId, req, key);
    }

    @Operation(summary = "List refunds and reversals of a payment", tags = "Online payments")
    @ApiPermission(Permission.BILLING_READ)
    @GetMapping("/payments/{paymentId}/reversals")
    public List<RefundService.ReversalView> reversals(@PathVariable UUID apartmentId, @PathVariable UUID paymentId) {
        return refunds.list(apartmentId, paymentId);
    }

    // ---- settlements
    @Operation(summary = "List settlements",
            description = "Newest first.",
            tags = "Settlements")
    @ApiPermission(Permission.RECONCILE)
    @GetMapping("/settlements")
    public PageResponse<SettlementService.SettlementView> settlements(@PathVariable UUID apartmentId,
                                                                      @RequestParam(required = false) Integer page,
                                                                      @RequestParam(required = false) Integer size) {
        return settlements.list(apartmentId, page, size);
    }

    @Operation(summary = "Get a settlement", tags = "Settlements")
    @ApiPermission(Permission.RECONCILE)
    @GetMapping("/settlements/{id}")
    public SettlementService.SettlementView settlement(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return settlements.get(apartmentId, id);
    }

    @Operation(summary = "Recheck a settlement", tags = "Settlements")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/settlements/{id}/recheck")
    public SettlementService.SettlementView recheck(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return settlements.recheck(apartmentId, id);
    }
}
