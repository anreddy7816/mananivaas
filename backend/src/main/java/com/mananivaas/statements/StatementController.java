package com.mananivaas.statements;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import com.mananivaas.attachments.AttachmentService;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Statements")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/statements")
public class StatementController {
    private final StatementService service;

    public StatementController(StatementService service) {
        this.service = service;
    }

    @Operation(summary = "Preview a monthly statement",
            description = "Calculated from the cashbook; writes nothing.")
    @ApiPermission(Permission.STATEMENT_PREPARE)
    @PostMapping("/preview")
    public StatementCalculator.Snapshot preview(@PathVariable UUID apartmentId, @Valid @RequestBody StatementService.PeriodRequest req) {
        return service.preview(apartmentId, req);
    }

    @Operation(summary = "Lock a month",
            description = "Cash movements back-dated into a locked month are refused.")
    @ApiPermission(Permission.STATEMENT_PREPARE)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public StatementService.StatementView lock(@PathVariable UUID apartmentId, @Valid @RequestBody StatementService.LockRequest req) {
        return service.lock(apartmentId, req);
    }

    @Operation(summary = "List statements",
            description = "Residents see published versions only.")
    @ApiPermission(Permission.STATEMENT_READ)
    @GetMapping
    public List<StatementService.StatementSummary> list(@PathVariable UUID apartmentId) {
        return service.list(apartmentId);
    }

    @Operation(summary = "Get a statement",
            description = "Residents see published versions only.")
    @ApiPermission(Permission.STATEMENT_READ)
    @GetMapping("/{id}")
    public StatementService.StatementView get(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return service.get(apartmentId, id);
    }

    @Operation(summary = "Publish a statement to residents")
    @ApiPermission(Permission.STATEMENT_PUBLISH)
    @PostMapping("/{id}/publish")
    public StatementService.StatementView publish(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return service.publish(apartmentId, id);
    }

    @Operation(summary = "Reopen a month",
            description = "Requires a reason.")
    @ApiPermission(Permission.STATEMENT_PUBLISH)
    @PostMapping("/{id}/reopen")
    public StatementService.StatementView reopen(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                 @Valid @RequestBody StatementService.ReasonRequest req) {
        return service.reopen(apartmentId, id, req);
    }

    @Operation(summary = "List attachments of the expenses in a statement",
            description = "Keyed by expense id. Residents get `RESIDENTS` files only.")
    @ApiPermission(Permission.STATEMENT_READ)
    @GetMapping("/{id}/attachments")
    public Map<UUID, List<AttachmentService.AttachmentView>> attachments(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return service.attachments(apartmentId, id);
    }

    @Operation(summary = "Download a statement as PDF",
            description = "Residents: published only. `locale`: `en-IN` or `te-IN`.")
    @ApiPermission(Permission.STATEMENT_READ)
    @ApiResponse(responseCode = "200", description = "Statement PDF",
            content = @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary")))
    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID apartmentId, @PathVariable UUID id, @RequestParam(required = false) String locale) {
        return file(service.document(apartmentId, id, "pdf", locale));
    }

    @Operation(summary = "Download a statement as CSV",
            description = "Residents: published only.")
    @ApiPermission(Permission.STATEMENT_READ)
    @ApiResponse(responseCode = "200", description = "Statement CSV",
            content = @Content(mediaType = "text/csv", schema = @Schema(type = "string", format = "binary")))
    @GetMapping("/{id}/csv")
    public ResponseEntity<byte[]> csv(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return file(service.document(apartmentId, id, "csv", null));
    }

    public static ResponseEntity<byte[]> file(StatementDocuments.Document d) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.contentType()))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(d.fileName()).build().toString())
                .body(d.bytes());
    }
}
