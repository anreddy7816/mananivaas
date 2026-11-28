package com.mananivaas.identity;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

import com.mananivaas.common.error.ApiException;

/**
 * Who must use a second factor and whether the current session has one. Privileged = active SUPER_ADMIN or an active
 * APARTMENT_ADMIN/TREASURER membership. Enforced everywhere except where {@code app.mfa.enforced=false} (local dev and
 * the general test suite; {@code MfaIT} runs with it on).
 */
@Component
public class MfaPolicy {
    public static final String MFA_REQUIRED = "MFA_REQUIRED";

    private final MfaProperties props;
    private final JdbcTemplate jdbc;

    public MfaPolicy(MfaProperties props, JdbcTemplate jdbc) {
        this.props = props;
        this.jdbc = jdbc;
    }

    public boolean enforced() {
        return props.enforced();
    }

    /** True if the user holds a privileged role anywhere (regardless of enforcement). */
    public boolean privileged(UUID userId) {
        Boolean b = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM users WHERE id = ? AND platform_role = 'SUPER_ADMIN' AND status = 'ACTIVE')
                    OR EXISTS (SELECT 1 FROM memberships WHERE user_id = ? AND status = 'ACTIVE'
                               AND role IN ('APARTMENT_ADMIN', 'TREASURER'))
                """, Boolean.class, userId, userId);
        return Boolean.TRUE.equals(b);
    }

    public boolean requiredFor(UUID userId) {
        return enforced() && privileged(userId);
    }

    /** Whether the current access token was issued after a second factor. */
    public static boolean sessionHasSecondFactor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof Jwt jwt
                && Boolean.TRUE.equals(jwt.getClaimAsBoolean(TokenService.MFA_CLAIM));
    }

    /** 403 MFA_REQUIRED when enforcement is on and the session lacks a second factor. */
    public void requireSecondFactor() {
        if (enforced() && !sessionHasSecondFactor()) {
            throw new ApiException(HttpStatus.FORBIDDEN, MFA_REQUIRED,
                    "Two-step verification is required for this role; set it up or sign in with your code");
        }
    }
}
