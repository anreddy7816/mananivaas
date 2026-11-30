package com.mananivaas.imports;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import com.mananivaas.common.error.ApiException;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Imports")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/imports")
public class ImportController {
    private final ImportService service;

    public ImportController(ImportService service) {
        this.service = service;
    }

    @Operation(summary = "Upload and validate an import file",
            description = "CSV or XLSX. Stores a preview only; no flats or members are written.")
    @ApiPermission(Permission.IMPORT)
    @PostMapping(value = "/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ImportService.PreviewResponse preview(@PathVariable UUID apartmentId, @RequestPart("file") MultipartFile file) {
        try {
            return service.preview(apartmentId, file.getOriginalFilename(), file.getBytes());
        } catch (IOException e) {
            throw ApiException.unprocessable("FILE_UNREADABLE", "The uploaded file could not be read");
        }
    }

    @Operation(summary = "Get an import preview")
    @ApiPermission(Permission.IMPORT)
    @GetMapping("/{importId}")
    public ImportService.PreviewResponse get(@PathVariable UUID apartmentId, @PathVariable UUID importId) {
        return service.get(apartmentId, importId);
    }

    @Operation(summary = "Commit an import",
            description = "Validates again; all or nothing.")
    @ApiPermission(Permission.IMPORT)
    @PostMapping("/{importId}/commit")
    public ImportService.CommitResponse commit(@PathVariable UUID apartmentId, @PathVariable UUID importId) {
        return service.commit(apartmentId, importId);
    }

    @Operation(summary = "Download row errors as CSV")
    @ApiPermission(Permission.IMPORT)
    @ApiResponse(responseCode = "200", description = "Row errors",
            content = @Content(mediaType = "text/csv", schema = @Schema(type = "string", format = "binary")))
    @GetMapping("/{importId}/errors.csv")
    public ResponseEntity<byte[]> errors(@PathVariable UUID apartmentId, @PathVariable UUID importId) {
        byte[] body = service.errorsCsv(apartmentId, importId).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"import-" + importId + "-errors.csv\"")
                .header("X-Content-Type-Options", "nosniff")
                .body(body);
    }
}
