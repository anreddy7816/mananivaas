package com.mananivaas.reporting;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.openapi.ApiPermission;
import com.mananivaas.membership.Permission;
import com.mananivaas.statements.StatementController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Exports")
@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}/exports")
public class ExportController {
    private final ExportService exports;

    public ExportController(ExportService exports) {
        this.exports = exports;
    }

    @Operation(summary = "Export dues",
            description = "`format`: `csv` or `pdf`. Audited.")
    @ApiPermission(Permission.EXPORT)
    @ApiResponse(responseCode = "200", description = "File content",
            content = {
            @Content(mediaType = "text/csv", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))})
    @GetMapping("/dues")
    public ResponseEntity<byte[]> dues(@PathVariable UUID apartmentId, @RequestParam(defaultValue = "csv") String format,
                                       @RequestParam(required = false) String locale) {
        return StatementController.file(exports.dues(apartmentId, format, locale));
    }

    @Operation(summary = "Export expenses",
            description = "`format`: `csv` or `pdf`. Audited.")
    @ApiPermission(Permission.EXPORT)
    @ApiResponse(responseCode = "200", description = "File content",
            content = {
            @Content(mediaType = "text/csv", schema = @Schema(type = "string", format = "binary")),
            @Content(mediaType = "application/pdf", schema = @Schema(type = "string", format = "binary"))})
    @GetMapping("/expenses")
    public ResponseEntity<byte[]> expenses(@PathVariable UUID apartmentId,
                                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(defaultValue = "csv") String format,
                                           @RequestParam(required = false) String locale) {
        return StatementController.file(exports.expenses(apartmentId, from, to, format, locale));
    }
}
