package com.mananivaas.membership;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The caller as seen inside one society: active roles and the membership row behind each. */
public record TenantPrincipal(UUID userId, UUID apartmentId, Map<Role, UUID> membershipByRole, boolean apartmentSuspended) {

    public Set<Role> roles() {
        return membershipByRole.keySet();
    }

    public boolean has(Role role) {
        return membershipByRole.containsKey(role);
    }

    public boolean can(Permission permission) {
        return permission.grantedToAny(roles());
    }

    /** True when the caller only sees their own flats (no admin/treasurer role). */
    public boolean residentOnly() {
        return !can(Permission.FLATS_READ_ALL);
    }
}
