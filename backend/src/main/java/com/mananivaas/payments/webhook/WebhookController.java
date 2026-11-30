package com.mananivaas.payments.webhook;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Public provider callback. Authenticated by the provider signature over the raw body, not by a
 * user token (spec §6). Responds 200 once the event is durably stored (processing and retries are
 * ours), 401 on verification failure, 404 for an unknown provider.
 */
@Tag(name = "Webhooks")
@RestController
public class WebhookController {
    private static final int MAX_BODY = 256 * 1024;

    private final WebhookService service;
    private final com.mananivaas.common.security.RateLimiter rateLimiter;
    private final int limitPerMinute;

    public WebhookController(WebhookService service, com.mananivaas.common.security.RateLimiter rateLimiter,
                             @org.springframework.beans.factory.annotation.Value("${app.security.webhook-rate-limit-per-minute:600}") int limitPerMinute) {
        this.service = service;
        this.rateLimiter = rateLimiter;
        this.limitPerMinute = limitPerMinute;
    }

    @Operation(summary = "Receive a provider event",
            description = "Authenticated by the provider signature over the raw body, not by a token. 200 once the event is "
                    + "stored; each event id is stored once. The body is the raw provider payload, at most 256 KiB.",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(mediaType = "*/*", schema = @Schema(type = "string", format = "binary"))))
    @SecurityRequirements
    @ApiResponse(responseCode = "200", description = "Event stored, or already stored", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "Signature verification failed", content = @Content)
    @ApiResponse(responseCode = "404", description = "Unknown provider", content = @Content)
    @ApiResponse(responseCode = "413", description = "`WEBHOOK_TOO_LARGE`", content = @Content)
    @PostMapping(path = "/api/v1/webhooks/payments/{provider}", consumes = MediaType.ALL_VALUE)
    public WebhookService.ReceiveResult receive(@PathVariable String provider, @RequestBody byte[] body, HttpServletRequest request) {
        // Generous per-IP cap before any signature work (providers retry non-2xx deliveries, so nothing is lost).
        rateLimiter.check("webhook-ip:" + request.getRemoteAddr(), limitPerMinute);
        if (body.length > MAX_BODY) {
            throw new com.mananivaas.common.error.ApiException(org.springframework.http.HttpStatus.PAYLOAD_TOO_LARGE,
                    "WEBHOOK_TOO_LARGE", "Webhook body too large");
        }
        Map<String, String> headers = new LinkedHashMap<>();
        for (String name : Collections.list(request.getHeaderNames())) {
            headers.put(name.toLowerCase(java.util.Locale.ROOT), request.getHeader(name));
        }
        return service.receive(provider, body, headers);
    }
}
