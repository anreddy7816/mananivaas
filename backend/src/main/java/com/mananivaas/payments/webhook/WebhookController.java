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

/**
 * Public provider callback. Authenticated by the provider signature over the raw body, not by a
 * user token (spec §6). Responds 200 once the event is durably stored (processing and retries are
 * ours), 401 on verification failure, 404 for an unknown provider.
 */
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
