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

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import com.mananivaas.attachments.Attachment;
import com.mananivaas.attachments.AttachmentService;
import com.mananivaas.billing.BillingController;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.web.PageResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;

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
    @Operation(summary = "List vendors", tags = "Vendors and categories")
    @ApiPermission(Permission.EXPENSE_READ)
    @GetMapping("/vendors")
    public List<ExpenseSetupService.VendorView> vendors(@PathVariable UUID apartmentId) {
        return setup.vendors(apartmentId);
    }

    @Operation(summary = "Create a vendor", tags = "Vendors and categories")
    @ApiPermission(Permission.EXPENSE_WRITE)
    @PostMapping("/vendors")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseSetupService.VendorView createVendor(@PathVariable UUID apartmentId, @Valid @RequestBody ExpenseSetupService.VendorRequest req) {
        return setup.createVendor(apartmentId, req);
    }

    @Operation(summary = "Update a vendor", tags = "Vendors and categories")
    @ApiPermission(Permission.EXPENSE_WRITE)
    @PatchMapping("/vendors/{id}")
    public ExpenseSetupService.VendorView updateVendor(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                       @Valid @RequestBody ExpenseSetupService.VendorRequest req) {
        return setup.updateVendor(apartmentId, id, req);
    }

    @Operation(summary = "List expense categories", tags = "Vendors and categories")
    @ApiPermission(Permission.STATEMENT_READ)
    @GetMapping("/expense-categories")
    public List<ExpenseSetupService.CategoryView> categories(@PathVariable UUID apartmentId) {
        return setup.categories(apartmentId);
    }

    @Operation(summary = "Create an expense category", tags = "Vendors and categories")
    @ApiPermission(Permission.EXPENSE_CATEGORY_WRITE)
    @PostMapping("/expense-categories")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseSetupService.CategoryView createCategory(@PathVariable UUID apartmentId,
                                                           @Valid @RequestBody ExpenseSetupService.CategoryRequest req) {
        return setup.createCategory(apartmentId, req);
    }

    @Operation(summary = "Update an expense category", tags = "Vendors and categories")
    @ApiPermission(Permission.EXPENSE_CATEGORY_WRITE)
    @PatchMapping("/expense-categories/{id}")
    public ExpenseSetupService.CategoryView updateCategory(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                           @Valid @RequestBody ExpenseSetupService.CategoryRequest req) {
        return setup.updateCategory(apartmentId, id, req);
    }

    // ---- expenses
    @Operation(summary = "List expenses",
            description = "Sort keys: `incurredDate`, `createdAt`, `number`, `amount` (`key,asc` or `key,desc`); default "
                    + "incurred date, newest first.",
            tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_READ)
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

    @Operation(summary = "Create a draft expense", tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_WRITE)
    @PostMapping("/expenses")
    @ResponseStatus(HttpStatus.CREATED)
    public ExpenseService.ExpenseView create(@PathVariable UUID apartmentId, @Valid @RequestBody ExpenseService.ExpenseRequest req) {
        return expenses.create(apartmentId, req);
    }

    @Operation(summary = "Get an expense", tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_READ)
    @GetMapping("/expenses/{id}")
    public ExpenseService.ExpenseView get(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return expenses.get(apartmentId, id);
    }

    /** Drafts only (spec §6). */
    @Operation(summary = "Update a draft expense",
            description = "Drafts only.",
            tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_WRITE)
    @PatchMapping("/expenses/{id}")
    public ExpenseService.ExpenseView update(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                             @Valid @RequestBody ExpenseService.ExpenseRequest req) {
        return expenses.update(apartmentId, id, req);
    }

    @Operation(summary = "Submit an expense for approval", tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_WRITE)
    @PostMapping("/expenses/{id}/submit")
    public ExpenseService.ExpenseView submit(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return expenses.submit(apartmentId, id);
    }

    @Operation(summary = "Approve a submitted expense",
            description = "No self-approval while the society has `expenseMakerChecker` on.",
            tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_APPROVE)
    @PostMapping("/expenses/{id}/approve")
    public ExpenseService.ExpenseView approve(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return expenses.approve(apartmentId, id);
    }

    @Operation(summary = "Reject a submitted expense", tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_APPROVE)
    @PostMapping("/expenses/{id}/reject")
    public ExpenseService.ExpenseView reject(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                             @Valid @RequestBody ExpenseService.ReasonRequest req) {
        return expenses.reject(apartmentId, id, req);
    }

    @Operation(summary = "Pay an approved expense",
            description = "Payment is separate from approval and may be made in parts.",
            tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_PAY)
    @PostMapping("/expenses/{id}/pay")
    public ExpenseService.ExpenseView pay(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                          @Valid @RequestBody ExpenseService.PayRequest req,
                                          @RequestHeader(name = BillingController.IDEMPOTENCY_HEADER, required = false) String key) {
        return expenses.pay(apartmentId, id, req, key);
    }

    @Operation(summary = "Reverse an expense payment", tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_CORRECT)
    @PostMapping("/expenses/{id}/payments/{paymentId}/reverse")
    public ExpenseService.ExpenseView reversePayment(@PathVariable UUID apartmentId, @PathVariable UUID id, @PathVariable UUID paymentId,
                                                     @Valid @RequestBody ExpenseService.ReasonRequest req) {
        return expenses.reversePayment(apartmentId, id, paymentId, req);
    }

    @Operation(summary = "Void an expense", tags = "Expenses")
    @ApiPermission(Permission.EXPENSE_CORRECT)
    @PostMapping("/expenses/{id}/void")
    public ExpenseService.ExpenseView voidExpense(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                  @Valid @RequestBody ExpenseService.ReasonRequest req) {
        return expenses.voidExpense(apartmentId, id, req);
    }

    // ---- attachments
    @Operation(summary = "Attach a file to an expense",
            description = "The type is detected from the content. Private by default and served only when the malware scan "
                    + "allows it; `RESIDENTS` visibility additionally needs `EXPENSE_APPROVE`.",
            tags = "Attachments")
    @ApiPermission(Permission.EXPENSE_WRITE)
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

    @Operation(summary = "Change who can see an attachment", tags = "Attachments")
    @ApiPermission(Permission.EXPENSE_APPROVE)
    @PatchMapping("/attachments/{attachmentId}")
    public AttachmentService.AttachmentView setVisibility(@PathVariable UUID apartmentId, @PathVariable UUID attachmentId,
                                                          @Valid @RequestBody VisibilityRequest req) {
        return attachments.setVisibility(apartmentId, attachmentId, req.visibility());
    }

    /** Retry the malware scan of a file in SCAN_FAILED (ADR-0013). */
    @Operation(summary = "Retry a failed malware scan",
            description = "For files in `SCAN_FAILED`.",
            tags = "Attachments")
    @ApiPermission(Permission.EXPENSE_WRITE)
    @PostMapping("/attachments/{attachmentId}/rescan")
    public AttachmentService.AttachmentView rescan(@PathVariable UUID apartmentId, @PathVariable UUID attachmentId) {
        return attachments.rescan(apartmentId, attachmentId);
    }

    @Operation(summary = "Download an attachment",
            description = "Residents get only `RESIDENTS` files of expenses in a published statement.",
            tags = "Attachments")
    @ApiPermission(Permission.STATEMENT_READ)
    @ApiResponse(responseCode = "200", description = "File content",
            content = @Content(mediaType = "*/*", schema = @Schema(type = "string", format = "binary")))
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
    @Operation(summary = "Water cost summary", tags = "Water")
    @ApiPermission(Permission.WATER_READ)
    @GetMapping("/water/summary")
    public WaterService.Summary waterSummary(@PathVariable UUID apartmentId,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return water.summary(apartmentId, from, to);
    }

    @Operation(summary = "List tanker deliveries",
            description = "Residents see approved deliveries only.",
            tags = "Water")
    @ApiPermission(Permission.WATER_READ)
    @GetMapping("/water/deliveries")
    public List<WaterService.Delivery> deliveries(@PathVariable UUID apartmentId,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return water.deliveries(apartmentId, from, to);
    }
}
