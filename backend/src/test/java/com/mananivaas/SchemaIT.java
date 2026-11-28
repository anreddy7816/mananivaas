package com.mananivaas;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.support.Repositories;

import com.mananivaas.common.persistence.TenantEntity;
import com.mananivaas.common.persistence.TenantRepository;
import com.mananivaas.support.AbstractIntegrationTest;
import com.mananivaas.support.Fixtures;
import com.mananivaas.tenancy.Apartment;
import com.mananivaas.tenancy.Block;

/** Flyway clean install, database-level tenant constraints, and repository isolation rules. */
class SchemaIT extends AbstractIntegrationTest {

    @Autowired
    Flyway flyway;
    @Autowired
    ApplicationContext context;

    @Test
    void flywayCleanInstallIsValid() {
        assertThat(flyway.info().pending()).isEmpty();
        flyway.validate();
        List<String> tables = jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = current_schema()", String.class);
        assertThat(tables).contains("apartments", "users", "memberships", "blocks", "flats", "flat_members",
                "invitations", "import_batches", "audit_events", "outbox_events", "refresh_tokens",
                // M3
                "gateway_accounts", "payment_orders", "payment_reversals", "receipts", "webhook_events", "settlements",
                "settlement_items", "bank_imports", "bank_statement_lines", "reconciliation_matches",
                // M4
                "vendors", "expense_categories", "expenses", "expense_payments", "tanker_deliveries", "attachments",
                "attachment_contents", "monthly_statements",
                // M5
                "notices", "notification_jobs");
    }

    @Test
    void compositeForeignKeyBlocksCrossTenantReferences() {
        Apartment a = fixtures.apartment("TEN-A");
        Apartment b = fixtures.apartment("TEN-B");
        Block blockOfB = fixtures.block(b, "X");
        // A flat in tenant A pointing at tenant B's block must be rejected by the database itself.
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO flats (id, apartment_id, block_id, flat_code) VALUES (?, ?, ?, '1')",
                UUID.randomUUID(), a.getId(), blockOfB.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_flats_block");
    }

    @Test
    void flatMemberCannotLinkMembershipOfAnotherTenant() {
        Fixtures.Society sa = fixtures.society("ISO-A");
        Fixtures.Society sb = fixtures.society("ISO-B");
        assertThatThrownBy(() -> jdbc.update("""
                        INSERT INTO flat_members (id, apartment_id, flat_id, membership_id, relationship, start_date)
                        VALUES (?, ?, ?, ?, 'OWNER', DATE '2026-01-01')""",
                UUID.randomUUID(), sa.id(), sa.flat1().getId(), sb.resident1Membership().getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_flat_members_membership");
    }

    @Test
    void onlyOneOpenBillingResponsiblePerFlat() {
        Fixtures.Society s = fixtures.society("BR-A");
        // flat1 already has resident1 as billing responsible
        assertThatThrownBy(() -> jdbc.update("""
                        INSERT INTO flat_members (id, apartment_id, flat_id, membership_id, relationship, start_date, billing_responsible)
                        VALUES (?, ?, ?, ?, 'TENANT', DATE '2026-02-01', true)""",
                UUID.randomUUID(), s.id(), s.flat1().getId(), s.adminMembership().getId()))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void tenantRepositoriesExposeNoUnscopedFinders() {
        Repositories repositories = new Repositories(context);
        List<String> violations = new ArrayList<>();
        int checked = 0;
        for (Class<?> domain : repositories) {
            if (!TenantEntity.class.isAssignableFrom(domain)) {
                continue;
            }
            Class<?> repoInterface = repositories.getRepositoryInformationFor(domain).orElseThrow().getRepositoryInterface();
            checked++;
            if (CrudRepository.class.isAssignableFrom(repoInterface) || !TenantRepository.class.isAssignableFrom(repoInterface)) {
                violations.add(repoInterface.getSimpleName());
            }
        }
        assertThat(checked).isGreaterThanOrEqualTo(7);
        assertThat(violations).as("Tenant repositories must extend TenantRepository, not CrudRepository").isEmpty();
    }
}
