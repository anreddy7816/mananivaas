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
import com.mananivaas.common.error.ApiException;

import jakarta.validation.Valid;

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

    @GetMapping("/bank-imports/{importId}")
    public ReconciliationService.PreviewResponse get(@PathVariable UUID apartmentId, @PathVariable UUID importId) {
        return service.get(apartmentId, importId);
    }

    @PostMapping("/bank-imports/{importId}/commit")
    public ReconciliationService.CommitResponse commit(@PathVariable UUID apartmentId, @PathVariable UUID importId) {
        return service.commit(apartmentId, importId);
    }

    @GetMapping("/reconciliation/unmatched")
    public ReconciliationService.UnmatchedResponse unmatched(@PathVariable UUID apartmentId, @RequestParam UUID accountId) {
        return service.unmatched(apartmentId, accountId);
    }

    @PostMapping("/reconciliation/matches")
    @ResponseStatus(HttpStatus.CREATED)
    public ReconciliationService.MatchResponse match(@PathVariable UUID apartmentId,
                                                     @Valid @RequestBody ReconciliationService.MatchRequest req) {
        return service.confirm(apartmentId, req);
    }

    @PostMapping("/reconciliation/lines/{lineId}/ignore")
    public ReconciliationService.MatchResponse ignore(@PathVariable UUID apartmentId, @PathVariable UUID lineId,
                                                      @Valid @RequestBody ReconciliationService.IgnoreRequest req) {
        return service.ignore(apartmentId, lineId, req);
    }
}
