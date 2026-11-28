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

import com.mananivaas.billing.BillingController;
import com.mananivaas.common.web.PageResponse;

import jakarta.validation.Valid;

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
    @GetMapping("/gateway-accounts")
    public List<GatewayAccountService.GatewayAccountView> gatewayAccounts(@PathVariable UUID apartmentId) {
        return gateways.list(apartmentId);
    }

    @PostMapping("/gateway-accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public GatewayAccountService.GatewayAccountView linkGateway(@PathVariable UUID apartmentId,
                                                                @Valid @RequestBody GatewayAccountService.CreateRequest req) {
        return gateways.create(apartmentId, req);
    }

    @PostMapping("/gateway-accounts/{id}/suspend")
    public GatewayAccountService.GatewayAccountView suspendGateway(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return gateways.suspend(apartmentId, id);
    }

    @GetMapping("/online-payments/availability")
    public GatewayAccountService.Availability availability(@PathVariable UUID apartmentId) {
        return gateways.availability(apartmentId);
    }

    // ---- payment orders
    @PostMapping("/payment-orders")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentOrderService.OrderView createOrder(@PathVariable UUID apartmentId,
                                                     @Valid @RequestBody PaymentOrderService.CreateOrderRequest req,
                                                     @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return orders.create(apartmentId, req, key);
    }

    @PostMapping("/payment-orders/quote")
    public PaymentOrderService.Quote quote(@PathVariable UUID apartmentId, @Valid @RequestBody PaymentOrderService.QuoteRequest req) {
        return orders.quote(apartmentId, req);
    }

    @GetMapping("/payment-orders/{orderId}")
    public PaymentOrderService.OrderView order(@PathVariable UUID apartmentId, @PathVariable UUID orderId) {
        return orders.get(apartmentId, orderId);
    }

    @GetMapping("/payment-orders")
    public PageResponse<PaymentOrderService.OrderView> orders(@PathVariable UUID apartmentId,
                                                              @RequestParam(required = false) UUID flatId,
                                                              @RequestParam(required = false) Integer page,
                                                              @RequestParam(required = false) Integer size) {
        return orders.list(apartmentId, flatId, page, size);
    }

    // ---- refunds
    @PostMapping("/payments/{paymentId}/refunds")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public RefundService.ReversalView refund(@PathVariable UUID apartmentId, @PathVariable UUID paymentId,
                                             @Valid @RequestBody RefundService.RefundRequest req,
                                             @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return refunds.refund(apartmentId, paymentId, req, key);
    }

    @GetMapping("/payments/{paymentId}/reversals")
    public List<RefundService.ReversalView> reversals(@PathVariable UUID apartmentId, @PathVariable UUID paymentId) {
        return refunds.list(apartmentId, paymentId);
    }

    // ---- settlements
    @GetMapping("/settlements")
    public PageResponse<SettlementService.SettlementView> settlements(@PathVariable UUID apartmentId,
                                                                      @RequestParam(required = false) Integer page,
                                                                      @RequestParam(required = false) Integer size) {
        return settlements.list(apartmentId, page, size);
    }

    @GetMapping("/settlements/{id}")
    public SettlementService.SettlementView settlement(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return settlements.get(apartmentId, id);
    }

    @PostMapping("/settlements/{id}/recheck")
    public SettlementService.SettlementView recheck(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return settlements.recheck(apartmentId, id);
    }
}
