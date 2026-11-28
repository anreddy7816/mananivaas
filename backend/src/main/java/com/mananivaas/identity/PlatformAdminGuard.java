package com.mananivaas.identity;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.security.CurrentUser;

/** Platform routes: the caller must be an active SUPER_ADMIN whose session used a second factor (when enforced). */
@Component
public class PlatformAdminGuard {
    private final UserRepository users;
    private final MfaPolicy mfa;

    public PlatformAdminGuard(UserRepository users, MfaPolicy mfa) {
        this.users = users;
        this.mfa = mfa;
    }

    public UUID requireSuperAdmin() {
        UUID id = CurrentUser.id();
        if (!users.findById(id).map(User::isSuperAdmin).orElse(false)) {
            throw ApiException.forbidden();
        }
        mfa.requireSecondFactor();
        return id;
    }
}
