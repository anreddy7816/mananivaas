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

import com.mananivaas.billing.BillingController;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.payments.PaymentService.AllocationPreview;
import com.mananivaas.payments.PaymentService.CreditApplication;
import com.mananivaas.payments.PaymentService.ManualPaymentRequest;
import com.mananivaas.payments.PaymentService.PaymentView;
import com.mananivaas.payments.PaymentService.PreviewRequest;
import com.mananivaas.payments.PaymentService.ReasonRequest;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class PaymentController {
    private final PaymentService service;

    public PaymentController(PaymentService service) {
        this.service = service;
    }

    @PostMapping("/payments/allocation-preview")
    public AllocationPreview preview(@PathVariable UUID apartmentId, @Valid @RequestBody PreviewRequest req) {
        return service.preview(apartmentId, req);
    }

    @PostMapping("/payments/manual")
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentView recordManual(@PathVariable UUID apartmentId, @Valid @RequestBody ManualPaymentRequest req,
                                    @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return service.recordManual(apartmentId, req, key);
    }

    @PostMapping("/payments/{paymentId}/confirm")
    public PaymentView confirm(@PathVariable UUID apartmentId, @PathVariable UUID paymentId) {
        return service.confirm(apartmentId, paymentId);
    }

    @PostMapping("/payments/{paymentId}/reject")
    public PaymentView reject(@PathVariable UUID apartmentId, @PathVariable UUID paymentId, @Valid @RequestBody ReasonRequest req) {
        return service.reject(apartmentId, paymentId, req);
    }

    @PostMapping("/payments/{paymentId}/reversals")
    public PaymentView reverse(@PathVariable UUID apartmentId, @PathVariable UUID paymentId, @Valid @RequestBody ReasonRequest req) {
        return service.reverse(apartmentId, paymentId, req);
    }

    @PostMapping("/flats/{flatId}/apply-credit")
    public CreditApplication applyCredit(@PathVariable UUID apartmentId, @PathVariable UUID flatId) {
        return service.applyCredit(apartmentId, flatId);
    }

    @GetMapping("/payments")
    public PageResponse<PaymentView> list(@PathVariable UUID apartmentId,
                                          @RequestParam(required = false) UUID flatId,
                                          @RequestParam(required = false) Payment.Status status,
                                          @RequestParam(required = false) Integer page,
                                          @RequestParam(required = false) Integer size,
                                          @RequestParam(required = false) String sort) {
        return service.list(apartmentId, flatId, status, page, size, sort);
    }

    @GetMapping("/payments/{paymentId}")
    public PaymentView get(@PathVariable UUID apartmentId, @PathVariable UUID paymentId) {
        return service.get(apartmentId, paymentId);
    }
}
