package com.mananivaas.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.mananivaas.common.AppProperties;
import com.mananivaas.common.util.Identifiers;

/**
 * Creates the first SUPER_ADMIN from {@code APP_BOOTSTRAP_SUPER_ADMIN_EMAIL} when none exists, and
 * emails a password-reset link. No password is ever configured through the environment.
 */
@Component
@Order(10)
public class SuperAdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SuperAdminBootstrap.class);

    private final AppProperties props;
    private final UserRepository users;
    private final AuthService auth;
    private final TransactionTemplate tx;

    public SuperAdminBootstrap(AppProperties props, UserRepository users, AuthService auth, TransactionTemplate tx) {
        this.props = props;
        this.users = users;
        this.auth = auth;
        this.tx = tx;
    }

    @Override
    public void run(ApplicationArguments args) {
        String raw = props.bootstrap() == null ? null : props.bootstrap().superAdminEmail();
        if (raw == null || raw.isBlank() || users.existsByPlatformRole("SUPER_ADMIN")) {
            return;
        }
        String email = Identifiers.normalizeEmail(raw).orElse(null);
        if (email == null) {
            log.warn("Bootstrap super admin email is invalid; skipped");
            return;
        }
        tx.executeWithoutResult(s -> {
            User u = users.findByEmail(email).orElseGet(() -> users.save(new User("Platform Admin", email, null, "en-IN")));
            u.grantSuperAdmin();
        });
        auth.requestPasswordReset(email, "bootstrap");
        log.info("Bootstrap super admin created for {}; password-reset email sent", Identifiers.mask(email));
    }
}
