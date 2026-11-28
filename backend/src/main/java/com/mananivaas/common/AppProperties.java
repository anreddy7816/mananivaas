package com.mananivaas.common;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(Security security, Web web, Demo demo, Bootstrap bootstrap) {

    public record Security(
            @NotBlank String jwtIssuer,
            @NotBlank String jwtAudience,
            /** HS256 secret, at least 32 bytes. Supplied via environment, never committed for non-dev. */
            @NotBlank @Size(min = 32) String jwtSecret,
            Duration accessTokenTtl,
            Duration refreshTokenTtl,
            Duration invitationTtl,
            Duration passwordResetTtl,
            boolean secureCookies,
            int authRateLimitPerMinute) {
    }

    public record Web(List<String> allowedOrigins, @NotBlank String publicBaseUrl) {
    }

    public record Demo(boolean seedEnabled, String password) {
    }

    public record Bootstrap(String superAdminEmail) {
    }
}
