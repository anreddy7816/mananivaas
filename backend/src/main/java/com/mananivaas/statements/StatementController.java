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

import com.mananivaas.attachments.AttachmentService;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/statements")
public class StatementController {
    private final StatementService service;

    public StatementController(StatementService service) {
        this.service = service;
    }

    @PostMapping("/preview")
    public StatementCalculator.Snapshot preview(@PathVariable UUID apartmentId, @Valid @RequestBody StatementService.PeriodRequest req) {
        return service.preview(apartmentId, req);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public StatementService.StatementView lock(@PathVariable UUID apartmentId, @Valid @RequestBody StatementService.LockRequest req) {
        return service.lock(apartmentId, req);
    }

    @GetMapping
    public List<StatementService.StatementSummary> list(@PathVariable UUID apartmentId) {
        return service.list(apartmentId);
    }

    @GetMapping("/{id}")
    public StatementService.StatementView get(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return service.get(apartmentId, id);
    }

    @PostMapping("/{id}/publish")
    public StatementService.StatementView publish(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return service.publish(apartmentId, id);
    }

    @PostMapping("/{id}/reopen")
    public StatementService.StatementView reopen(@PathVariable UUID apartmentId, @PathVariable UUID id,
                                                 @Valid @RequestBody StatementService.ReasonRequest req) {
        return service.reopen(apartmentId, id, req);
    }

    @GetMapping("/{id}/attachments")
    public Map<UUID, List<AttachmentService.AttachmentView>> attachments(@PathVariable UUID apartmentId, @PathVariable UUID id) {
        return service.attachments(apartmentId, id);
    }

    @GetMapping("/{id}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID apartmentId, @PathVariable UUID id, @RequestParam(required = false) String locale) {
        return file(service.document(apartmentId, id, "pdf", locale));
    }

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
