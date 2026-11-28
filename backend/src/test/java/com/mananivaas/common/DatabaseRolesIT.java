package com.mananivaas.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;

import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;

/** The application's own connection is the restricted runtime role (ADR-0015). */
class DatabaseRolesIT extends AbstractIntegrationTest {

    @Autowired
    DatabaseRoleCheck roleCheck;

    @Test
    void runtimeRoleReadsAndWritesRowsButCannotChangeSchemaOrRewriteHistory() {
        Fixtures.Society s = fixtures.society("ROLE-A"); // ordinary inserts work
        assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo(APP_ROLE);
        assertThat(roleCheck.canChangeSchema()).isFalse();

        // ordinary row updates and deletes on business tables are allowed
        jdbc.update("UPDATE apartments SET name = name WHERE id = ?", s.id());

        // no DDL, no TRUNCATE, no access to migration history
        assertDenied("CREATE TABLE sneaky (id int)");
        assertDenied("DROP TABLE apartments");
        assertDenied("ALTER TABLE users ADD COLUMN sneaky int");
        assertDenied("TRUNCATE TABLE audit_events");
        assertDenied("SELECT count(*) FROM flyway_schema_history");

        // audit log and cashbook are insert-only
        admin().update("""
                INSERT INTO audit_events (id, apartment_id, actor_user_id, action, entity_type, entity_id, changes, occurred_at)
                VALUES (gen_random_uuid(), ?, NULL, 'TEST', 'APARTMENT', ?, '{}'::jsonb, now())""", s.id(), s.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE action = 'TEST'", Integer.class)).isEqualTo(1);
        assertDenied("UPDATE audit_events SET action = 'X'");
        assertDenied("DELETE FROM audit_events");
        assertDenied("UPDATE cashbook_entries SET amount = 0");
        assertDenied("DELETE FROM cashbook_entries");
    }

    private void assertDenied(String sql) {
        assertThatThrownBy(() -> jdbc.execute(sql)).as(sql).isInstanceOf(DataAccessException.class)
                .rootCause().hasMessageMatching("(?s).*(permission denied|must be owner).*");
    }
}
