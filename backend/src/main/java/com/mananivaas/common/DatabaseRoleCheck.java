package com.mananivaas.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Warns at startup when the application's database login can change the schema (ADR-0015): it should be the
 * restricted runtime role, with migrations run by a separate owner login. Silent in the dev profile.
 */
@Component
public class DatabaseRoleCheck {
    private static final Logger log = LoggerFactory.getLogger(DatabaseRoleCheck.class);

    private final JdbcTemplate jdbc;
    private final Environment env;

    public DatabaseRoleCheck(JdbcTemplate jdbc, Environment env) {
        this.jdbc = jdbc;
        this.env = env;
    }

    /** True when the current login owns the schema's tables or may create objects in it. */
    public boolean canChangeSchema() {
        Boolean b = jdbc.queryForObject("""
                SELECT has_schema_privilege(current_user, current_schema(), 'CREATE')
                    OR EXISTS (SELECT 1 FROM pg_tables WHERE schemaname = current_schema() AND tableowner = current_user)
                """, Boolean.class);
        return Boolean.TRUE.equals(b);
    }

    @EventListener(ApplicationReadyEvent.class)
    void check() {
        if (env.acceptsProfiles(Profiles.of("dev"))) {
            return;
        }
        if (canChangeSchema()) {
            log.warn("The application connects with a database login that can change the schema. Use a restricted runtime "
                    + "role (DATABASE_USERNAME) and a separate migration login (DATABASE_MIGRATION_USERNAME); see ADR-0015.");
        }
    }
}
