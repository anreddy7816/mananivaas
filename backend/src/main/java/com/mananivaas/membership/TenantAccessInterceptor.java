package com.mananivaas.membership;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import com.mananivaas.common.error.ApiException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Safety net for every {@code /api/v1/apartments/{apartmentId}/**} route: the caller must hold an
 * active membership, and suspended societies are read-only. Controllers still check the specific
 * permission via {@link TenantAccess#require}.
 */
@Component
public class TenantAccessInterceptor implements HandlerInterceptor {
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final TenantAccess access;
    private final com.mananivaas.identity.MfaPolicy mfa;

    public TenantAccessInterceptor(TenantAccess access, com.mananivaas.identity.MfaPolicy mfa) {
        this.access = access;
        this.mfa = mfa;
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(vars instanceof Map<?, ?> map) || !map.containsKey("apartmentId")) {
            return true;
        }
        UUID apartmentId;
        try {
            apartmentId = UUID.fromString(((Map<String, String>) map).get("apartmentId"));
        } catch (IllegalArgumentException e) {
            throw ApiException.notFound("TENANT_NOT_FOUND");
        }
        TenantPrincipal principal = access.principal(apartmentId);
        if (principal.apartmentSuspended() && !SAFE_METHODS.contains(request.getMethod())) {
            throw new ApiException(HttpStatus.FORBIDDEN, "TENANT_SUSPENDED",
                    "This society is suspended; records remain readable and exportable");
        }
        // Admin MFA (spec §8): admin and treasurer sessions need a second factor in this society.
        if (principal.has(Role.APARTMENT_ADMIN) || principal.has(Role.TREASURER)) {
            mfa.requireSecondFactor();
        }
        return true;
    }
}
