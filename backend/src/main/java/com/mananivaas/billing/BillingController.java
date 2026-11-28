package com.mananivaas.billing;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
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

import com.mananivaas.billing.BillingRuleService.RuleRequest;
import com.mananivaas.billing.BillingRuleService.RuleResponse;
import com.mananivaas.billing.InvoiceService.AdjustmentRequest;
import com.mananivaas.billing.InvoiceService.ArrearsResponse;
import com.mananivaas.billing.InvoiceService.GenerateResponse;
import com.mananivaas.billing.InvoiceService.InvoiceDetail;
import com.mananivaas.billing.InvoiceService.InvoiceSummary;
import com.mananivaas.billing.InvoiceService.PeriodRequest;
import com.mananivaas.billing.InvoiceService.PreviewResponse;
import com.mananivaas.common.web.PageResponse;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class BillingController {
    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final BillingRuleService rules;
    private final InvoiceService invoices;
    private final DuesService dues;

    public BillingController(BillingRuleService rules, InvoiceService invoices, DuesService dues) {
        this.rules = rules;
        this.invoices = invoices;
        this.dues = dues;
    }

    @GetMapping("/billing-rules")
    public List<RuleResponse> rules(@PathVariable UUID apartmentId) {
        return rules.list(apartmentId);
    }

    @PostMapping("/billing-rules")
    @ResponseStatus(HttpStatus.CREATED)
    public RuleResponse createRule(@PathVariable UUID apartmentId, @Valid @RequestBody RuleRequest req) {
        return rules.create(apartmentId, req);
    }

    @PostMapping("/invoices/preview")
    public PreviewResponse preview(@PathVariable UUID apartmentId, @Valid @RequestBody PeriodRequest req) {
        return invoices.preview(apartmentId, req);
    }

    @PostMapping("/invoices/generate")
    @ResponseStatus(HttpStatus.CREATED)
    public GenerateResponse generate(@PathVariable UUID apartmentId, @Valid @RequestBody PeriodRequest req,
                                     @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String key) {
        return invoices.generate(apartmentId, req, key);
    }

    @PostMapping("/invoices/arrears")
    public ArrearsResponse arrears(@PathVariable UUID apartmentId) {
        return invoices.convertOpeningBalances(apartmentId);
    }

    @GetMapping("/invoices")
    public PageResponse<InvoiceSummary> list(@PathVariable UUID apartmentId,
                                             @RequestParam(required = false) UUID flatId,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate period,
                                             @RequestParam(required = false) Invoice.Status status,
                                             @RequestParam(required = false) Invoice.Type type,
                                             @RequestParam(required = false) Integer page,
                                             @RequestParam(required = false) Integer size,
                                             @RequestParam(required = false) String sort) {
        return invoices.list(apartmentId, flatId, period, status, type, page, size, sort);
    }

    @GetMapping("/invoices/{invoiceId}")
    public InvoiceDetail detail(@PathVariable UUID apartmentId, @PathVariable UUID invoiceId) {
        return invoices.detail(apartmentId, invoiceId);
    }

    @PostMapping("/invoices/{invoiceId}/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public InvoiceDetail adjust(@PathVariable UUID apartmentId, @PathVariable UUID invoiceId,
                                @Valid @RequestBody AdjustmentRequest req,
                                @RequestHeader(name = IDEMPOTENCY_HEADER, required = false) String key) {
        return invoices.adjust(apartmentId, invoiceId, req, key);
    }

    @GetMapping("/dues")
    public DuesService.DuesResponse dues(@PathVariable UUID apartmentId,
                                         @RequestParam(required = false) String q,
                                         @RequestParam(required = false) DuesService.DueStatus status,
                                         @RequestParam(required = false) Integer page,
                                         @RequestParam(required = false) Integer size) {
        return dues.dues(apartmentId, q, status, page, size);
    }
}
