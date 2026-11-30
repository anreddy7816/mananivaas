package com.mananivaas.reconciliation;

import java.io.IOException;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import com.mananivaas.common.error.ApiException;

import jakarta.validation.Valid;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Reconciliation")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class ReconciliationController {
    private final ReconciliationService service;
    private final ObjectMapper json;

    public ReconciliationController(ReconciliationService service, ObjectMapper json) {
        this.service = service;
        this.json = json;
    }

    /** Multipart: {@code file} (CSV), {@code accountId}, {@code mapping} (JSON, see BankStatementParser.Mapping). */
    @Operation(summary = "Upload and preview a bank statement",
            description = "CSV `file`, with the column `mapping` as a JSON string. Nothing is posted.")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping(value = "/bank-imports/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ReconciliationService.PreviewResponse preview(@PathVariable UUID apartmentId, @RequestPart("file") MultipartFile file,
                                                         @RequestParam("accountId") UUID accountId,
                                                         @RequestParam("mapping") String mapping) {
        BankStatementParser.Mapping m;
        try {
            m = json.readValue(mapping, BankStatementParser.Mapping.class);
        } catch (IOException e) {
            throw ApiException.badRequest("MAPPING_INVALID", "The column mapping is not valid JSON");
        }
        try {
            return service.preview(apartmentId, accountId, file.getOriginalFilename(), file.getBytes(), m);
        } catch (IOException e) {
            throw ApiException.unprocessable("FILE_UNREADABLE", "The uploaded file could not be read");
        }
    }

    @Operation(summary = "Get a bank import preview")
    @ApiPermission(Permission.RECONCILE)
    @GetMapping("/bank-imports/{importId}")
    public ReconciliationService.PreviewResponse get(@PathVariable UUID apartmentId, @PathVariable UUID importId) {
        return service.get(apartmentId, importId);
    }

    @Operation(summary = "Commit a bank import")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/bank-imports/{importId}/commit")
    public ReconciliationService.CommitResponse commit(@PathVariable UUID apartmentId, @PathVariable UUID importId) {
        return service.commit(apartmentId, importId);
    }

    @Operation(summary = "List unmatched items of an account")
    @ApiPermission(Permission.RECONCILE)
    @GetMapping("/reconciliation/unmatched")
    public ReconciliationService.UnmatchedResponse unmatched(@PathVariable UUID apartmentId, @RequestParam UUID accountId) {
        return service.unmatched(apartmentId, accountId);
    }

    @Operation(summary = "Confirm a match")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/reconciliation/matches")
    @ResponseStatus(HttpStatus.CREATED)
    public ReconciliationService.MatchResponse match(@PathVariable UUID apartmentId,
                                                     @Valid @RequestBody ReconciliationService.MatchRequest req) {
        return service.confirm(apartmentId, req);
    }

    @Operation(summary = "Ignore a bank statement line")
    @ApiPermission(Permission.RECONCILE)
    @PostMapping("/reconciliation/lines/{lineId}/ignore")
    public ReconciliationService.MatchResponse ignore(@PathVariable UUID apartmentId, @PathVariable UUID lineId,
                                                      @Valid @RequestBody ReconciliationService.IgnoreRequest req) {
        return service.ignore(apartmentId, lineId, req);
    }
}
