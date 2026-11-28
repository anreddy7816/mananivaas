package com.mananivaas.expenses;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.mananivaas.attachments.Attachment;
import com.mananivaas.attachments.AttachmentService;
import com.mananivaas.billing.BillingController;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.web.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class ExpenseController {
    private final ExpenseService expenses;
    private final ExpenseSetupService setup;
    private final AttachmentService attachments;
    private final WaterService water;

    public ExpenseController(ExpenseService expenses, ExpenseSetupService setup, AttachmentService attachments, WaterService water) {
        this.expenses = expenses;
        this.setup = setup;
        this.attachments = attachments;
        this.water = water;
    }

    // ---- vendors and categories
    @GetMapping("/vendors")
    public List<ExpenseSetupService.VendorView> vendors(@PathVariable UUID apartmentId) {
        return setup.vendors(apartmentId);
    }

    @PostMapping("/vendors")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseSetupService.VendorView createVendor(@PathVariable UUID apartmentId, @Valid @RequestBody ExpenseSetupService.VendorRequest req) {
        return setup.createVendor(apartmentId, req);
    }

    @PatchMapping("/vendors/{id}")
    public ExpenseSetupService.VendorView updateVendor(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                       @Valid @RequestBody ExpenseSetupService.VendorRequest req) {
        return setup.updateVendor(apartmentId, id, req);
    }

    @GetMapping("/expense-categories")
    public List<ExpenseSetupService.CategoryView> categories(@PathVariable UUID apartmentId) {
        return setup.categories(apartmentId);
    }

    @PostMapping("/expense-categories")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseSetupService.CategoryView createCategory(@PathVariable UUID apartmentId,
                                                           @Valid @RequestBody ExpenseSetupService.CategoryRequest req) {
        return setup.createCategory(apartmentId, req);
    }

    @PatchMapping("/expense-categories/{id}")
    public ExpenseSetupService.CategoryView updateCategory(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                           @Valid @RequestBody ExpenseSetupService.CategoryRequest req) {
        return setup.updateCategory(apartmentId, id, req);
    }

    // ---- expenses
    @GetMapping("/expenses")
    public PageResponse<ExpenseService.ExpenseView> list(@PathVariable UUID apartmentId,
                                                         @RequestParam(required = false) Expense.Status status,
                                                         @RequestParam(required = false) UUID categoryId,
                                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                         @RequestParam(required = false) Integer page,
                                                         @RequestParam(required = false) Integer size,
                                                         @RequestParam(required = false) String sort) {
        return expenses.list(apartmentId, status, categoryId, from, to, page, size, sort);
    }

    @PostMapping("/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseService.ExpenseView create(@PathVariable UUID apartmentId, @Valid @RequestBody ExpenseService.ExpenseRequest req) {
        return expenses.create(apartmentId, req);
    }

    @GetMapping("/expenses/{id}")
    public ExpenseService.ExpenseView get(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return expenses.get(apartmentId, id);
    }

    /** Drafts only (spec §6). */
    @PatchMapping("/expenses/{id}")
    public ExpenseService.ExpenseView update(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                             @Valid @RequestBody ExpenseService.ExpenseRequest req) {
        return expenses.update(apartmentId, id, req);
    }

    @PostMapping("/expenses/{id}/submit")
    public ExpenseService.ExpenseView submit(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return expenses.submit(apartmentId, id);
    }

    @PostMapping("/expenses/{id}/approve")
    public ExpenseService.ExpenseView approve(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return expenses.approve(apartmentId, id);
    }

    @PostMapping("/expenses/{id}/reject")
    public ExpenseService.ExpenseView reject(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                             @Valid @RequestBody ExpenseService.ReasonRequest req) {
        return expenses.reject(apartmentId, id, req);
    }

    @PostMapping("/expenses/{id}/pay")
    public ExpenseService.ExpenseView pay(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                          @Valid @RequestBody ExpenseService.PayRequest req,
                                          @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return expenses.pay(apartmentId, id, req, key);
    }

    @PostMapping("/expenses/{id}/payments/{paymentId}/reverse")
    public ExpenseService.ExpenseView reversePayment(@PathVariable UUID apartmentId, @PathVariable UUID id, @PathVariable UUID paymentId,
                                                     @Valid @RequestBody ExpenseService.ReasonRequest req) {
        return expenses.reversePayment(apartmentId, id, paymentId, req);
    }

    @PostMapping("/expenses/{id}/void")
    public ExpenseService.ExpenseView voidExpense(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                  @Valid @RequestBody ExpenseService.ReasonRequest req) {
        return expenses.voidExpense(apartmentId, id, req);
    }

    // ---- attachments
    @PostMapping(value = "/expenses/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public AttachmentService.AttachmentView upload(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                   @RequestPart("file") MultipartFile file,
                                                   @RequestParam(required = false) Attachment.Visibility visibility) {
        try {
            return attachments.upload(apartmentId, Attachment.OwnerType.EXPENSE, id, file.getOriginalFilename(), file.getBytes(), visibility);
        } catch (IOException e) {
            throw ApiException.unprocessable("FILE_UNREADABLE", "The uploaded file could not be read");
        }
    }

    public record VisibilityRequest(@NotNull Attachment.Visibility visibility) {
    }

    @PatchMapping("/attachments/{attachmentId}")
    public AttachmentService.AttachmentView setVisibility(@PathVariable UUID apartmentId, @PathVariable UUID attachmentId,
                                                          @Valid @RequestBody VisibilityRequest req) {
        return attachments.setVisibility(apartmentId, attachmentId, req.visibility());
    }

    /** Retry the malware scan of a file in SCAN_FAILED (ADR-0013). */
    @PostMapping("/attachments/{attachmentId}/rescan")
    public AttachmentService.AttachmentView rescan(@PathVariable UUID apartmentId, @PathVariable UUID attachmentId) {
        return attachments.rescan(apartmentId, attachmentId);
    }

    @GetMapping("/attachments/{attachmentId}")
    public ResponseEntity<byte[]> download(@PathVariable UUID apartmentId, @PathVariable UUID attachmentId) {
        AttachmentService.Content c = attachments.download(apartmentId, attachmentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.mime()))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(c.fileName()).build().toString())
                .body(c.bytes());
    }

    // ---- water (screen 6)
    @GetMapping("/water/summary")
    public WaterService.Summary waterSummary(@PathVariable UUID apartmentId,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return water.summary(apartmentId, from, to);
    }

    @GetMapping("/water/deliveries")
    public List<WaterService.Delivery> deliveries(@PathVariable UUID apartmentId,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return water.deliveries(apartmentId, from, to);
    }
}
