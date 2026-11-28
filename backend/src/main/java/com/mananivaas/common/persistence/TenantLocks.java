package com.mananivaas.common.persistence;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transaction-scoped PostgreSQL advisory locks, e.g. to serialize invoice generation per society.
 * Released automatically at commit/rollback; works across application instances.
 */
@Component
public class TenantLocks {
    private final JdbcTemplate jdbc;

    public TenantLocks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID apartmentId, String scope) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, scope + ":" + apartmentId);
    }
}
