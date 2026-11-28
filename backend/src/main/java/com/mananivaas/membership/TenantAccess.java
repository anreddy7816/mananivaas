package com.mananivaas.membership;

import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.CurrentUser;

/**
 * Resolves and checks the caller's roles in a society from the database on every request
 * (ADR-0003), so revoking a membership takes effect immediately.
 *
 * <ul>
 *   <li>No active membership (or unknown/foreign society) &rarr; 404 {@code TENANT_NOT_FOUND}.</li>
 *   <li>Member without the permission &rarr; 403 {@code PERMISSION_DENIED}.</li>
 * </ul>
 */
@Service
public class TenantAccess {
    private static final String CACHE_ATTR = TenantAccess.class.getName() + ".principal.";

    private final JdbcTemplate jdbc;

    public TenantAccess(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public TenantPrincipal principal(UUID apartmentId) {
        UUID userId = CurrentUser.id();
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        String key = CACHE_ATTR + apartmentId + "." + userId;
        if (attrs != null && attrs.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof TenantPrincipal cached) {
            return cached;
        }
        Map<Role, UUID> byRole = new EnumMap<>(Role.class);
        boolean[] suspended = {false};
        jdbc.query("""
                SELECT m.id, m.role, a.status AS apartment_status
                FROM memberships m
                JOIN users u ON u.id = m.user_id
                JOIN apartments a ON a.id = m.apartment_id
                WHERE m.apartment_id = ? AND m.user_id = ? AND m.status = 'ACTIVE' AND u.status = 'ACTIVE'
                """, rs -> {
            byRole.put(Role.valueOf(rs.getString("role")), rs.getObject("id", UUID.class));
            suspended[0] = "SUSPENDED".equals(rs.getString("apartment_status"));
        }, apartmentId, userId);
        if (byRole.isEmpty()) {
            throw ApiException.notFound("TENANT_NOT_FOUND");
        }
        TenantPrincipal principal = new TenantPrincipal(userId, apartmentId, Map.copyOf(byRole), suspended[0]);
        if (attrs != null) {
            attrs.setAttribute(key, principal, RequestAttributes.SCOPE_REQUEST);
        }
        return principal;
    }

    public TenantPrincipal require(UUID apartmentId, Permission permission) {
        TenantPrincipal p = principal(apartmentId);
        if (!p.can(permission)) {
            throw ApiException.forbidden();
        }
        return p;
    }
}
