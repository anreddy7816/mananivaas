package com.mananivaas.identity;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Admin MFA (spec §8). {@code enforced}: APARTMENT_ADMIN, TREASURER and SUPER_ADMIN must sign in with a second factor
 * before using privileged routes (default true). {@code encryptionKey}: Base64 of 32 random bytes (AES-256-GCM) protecting
 * stored TOTP secrets; supplied from the secret store, never committed for non-dev environments.
 */
@ConfigurationProperties("app.mfa")
public record MfaProperties(Boolean enforced, String encryptionKey, String issuer, Duration challengeTtl, Integer maxAttempts) {
    public MfaProperties {
        enforced = enforced == null || enforced;
        issuer = issuer == null || issuer.isBlank() ? "MyApartment" : issuer;
        challengeTtl = challengeTtl == null ? Duration.ofMinutes(5) : challengeTtl;
        maxAttempts = maxAttempts == null ? 5 : maxAttempts;
    }
}
