package com.mananivaas.payments.provider;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code app.payments.*}. The mock provider is off unless explicitly enabled (dev and test profiles).
 * No real provider exists until the owner approves one (spec §7, ADR-0006).
 */
@ConfigurationProperties(prefix = "app.payments")
public record PaymentProperties(
        @DefaultValue Mock mock,
        /** How long a payment order may be paid before it expires. */
        @DefaultValue("PT30M") Duration orderTtl,
        /** Max processing attempts for a webhook event before it is dead-lettered. */
        @DefaultValue("8") int maxEventAttempts,
        /** Basis for retry backoff (doubles per attempt, capped at one hour). */
        @DefaultValue("PT30S") Duration retryBase) {

    public record Mock(
            @DefaultValue("false") boolean enabled,
            String webhookSecret,
            @DefaultValue("PT5M") Duration replayTolerance,
            /** When true, refunds requested through the API are completed by a mock webhook after commit. */
            @DefaultValue("true") boolean autoCompleteRefunds) {
    }
}
