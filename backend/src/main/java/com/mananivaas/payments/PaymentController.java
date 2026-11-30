package com.mananivaas.payments;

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
import com.mananivaas.payments.PaymentService.AllocationPreview;
import com.mananivaas.payments.PaymentService.CreditApplication;
import com.mananivaas.payments.PaymentService.ManualPaymentRequest;
import com.mananivaas.payments.PaymentService.PaymentView;
import com.mananivaas.payments.PaymentService.PreviewRequest;
import com.mananivaas.payments.PaymentService.ReasonRequest;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Payments")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class PaymentController {
    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @Operation(summary = "Preview payment allocation")
    @ApiPermission(Permission.PAYMENT_RECORD)
    @PostMapping("/payments/allocation-preview")
    public AllocationPreview preview(@PathVariable UUID apartmentId, @Valid @RequestBody PreviewRequest req) {
        return service.preview(apartmentId, req);
    }

    @Operation(summary = "Record a manual payment",
            description = "`confirmNow` additionally needs `PAYMENT_CONFIRM`.")
    @ApiPermission(Permission.PAYMENT_RECORD)
    @PostMapping("/payments/manual")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentView recordManual(@PathVariable UUID apartmentId, @Valid @RequestBody ManualPaymentRequest req,
                                    @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return service.recordManual(apartmentId, req, key);
    }

    @Operation(summary = "Confirm a pending payment",
            description = "Issues the receipt in the same transaction.")
    @ApiPermission(Permission.PAYMENT_CONFIRM)
    @PostMapping("/payments/{paymentId}/confirm")
    public PaymentView confirm(@PathVariable UUID apartmentId, @PathVariable UUID paymentId) {
        return service.confirm(apartmentId, paymentId);
    }

    @Operation(summary = "Reject a pending payment")
    @ApiPermission(Permission.PAYMENT_CONFIRM)
    @PostMapping("/payments/{paymentId}/reject")
    public PaymentView reject(@PathVariable UUID apartmentId, @PathVariable UUID paymentId, @Valid @RequestBody ReasonRequest req) {
        return service.reject(apartmentId, paymentId, req);
    }

    @Operation(summary = "Reverse a payment")
    @ApiPermission(Permission.PAYMENT_REVERSE)
    @PostMapping("/payments/{paymentId}/reversals")
    public PaymentView reverse(@PathVariable UUID apartmentId, @PathVariable UUID paymentId, @Valid @RequestBody ReasonRequest req) {
        return service.reverse(apartmentId, paymentId, req);
    }

    @Operation(summary = "Apply a flat's advance credit to open invoices")
    @ApiPermission(Permission.PAYMENT_CONFIRM)
    @PostMapping("/flats/{flatId}/apply-credit")
    public CreditApplication applyCredit(@PathVariable UUID apartmentId, @PathVariable UUID flatId) {
        return service.applyCredit(apartmentId, flatId);
    }

    @Operation(summary = "List payments",
            description = "Residents see their own flats only. Sort keys: `paidOn`, `createdAt`, `number` (`key,asc` or "
                    + "`key,desc`); default paid date, newest first.")
    @ApiPermission(Permission.BILLING_READ_OWN)
    @GetMapping("/payments")
    public PageResponse<PaymentView> list(@PathVariable UUID apartmentId,
                                          @RequestParam(required = false) UUID flatId,
                                          @RequestParam(required = false) Payment.Status status,
                                          @RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer size,
                                          @RequestParam(required = false) String sort) {
        return service.list(apartmentId, flatId, status, page, size, sort);
    }

    @Operation(summary = "Get a payment",
            description = "Residents: own flats only.")
    @ApiPermission(Permission.BILLING_READ_OWN)
    @GetMapping("/payments/{paymentId}")
    public PaymentView get(@PathVariable UUID apartmentId, @PathVariable UUID paymentId) {
        return service.get(apartmentId, paymentId);
    }
}
