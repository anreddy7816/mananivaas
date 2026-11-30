package com.mananivaas.receipts;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Receipts")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/receipts")
public class ReceiptController {
    private final ReceiptService service;

    public ReceiptController(ReceiptService service) {
        this.service = service;
    }

    @Operation(summary = "Get a receipt",
            description = "Residents: own flats only.")
    @ApiPermission(Permission.BILLING_READ_OWN)
    @GetMapping("/{receiptId}")
    public ReceiptService.ReceiptView get(@PathVariable UUID apartmentId, @PathVariable UUID receiptId) {
        return service.get(apartmentId, receiptId);
    }

    /** Staff lookup to verify a presented receipt: {@code ?number=RCP-000123}. */
    @Operation(summary = "Look up a receipt by number",
            description = "Staff check of a presented receipt, e.g. `RCP-000123`.")
    @ApiPermission(Permission.BILLING_READ)
    @GetMapping(params = "number")
    public ReceiptService.ReceiptView byNumber(@PathVariable UUID apartmentId, @RequestParam String number) {
        return service.byNumber(apartmentId, number);
    }

    @Operation(summary = "Download a receipt PDF",
            description = "Residents: own flats only. `locale`: `en-IN` or `te-IN`.")
    @ApiPermission(Permission.BILLING_READ_OWN)
    @ApiResponse(responseCode = "200", description = "Receipt PDF",
            content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary")))
    @GetMapping("/{receiptId}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID apartmentId, @PathVariable UUID receiptId,
                                      @RequestParam(required = false) String locale) {
        ReceiptService.Pdf pdf = service.pdf(apartmentId, receiptId, locale);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore()) // private financial document; never cached by shared caches
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(pdf.fileName()).build().toString())
                .body(pdf.content());
    }
}
