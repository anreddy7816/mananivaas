package com.mananivaas.membership;

import static com.mananivaas.membership.Role.APARTMENT_ADMIN;
import static com.mananivaas.membership.Role.RESIDENT;
import static com.mananivaas.membership.Role.TREASURER;

import java.util.EnumSet;
import java.util.Set;

/**
 * Role matrix. Single source of truth for authorization inside a tenant; documented in
 * docs/role-matrix.md. Residents' row-level (own flat) restrictions are applied in services.
 */
public enum Permission {
    SETTINGS_READ(APARTMENT_ADMIN, TREASURER, RESIDENT),
    SETTINGS_WRITE(APARTMENT_ADMIN),
    FLATS_READ_ALL(APARTMENT_ADMIN, TREASURER),
    FLATS_READ_OWN(APARTMENT_ADMIN, TREASURER, RESIDENT),
    FLATS_WRITE(APARTMENT_ADMIN),
    MEMBERS_READ(APARTMENT_ADMIN, TREASURER),
    MEMBERS_WRITE(APARTMENT_ADMIN),
    IMPORT(APARTMENT_ADMIN),
    AUDIT_READ(APARTMENT_ADMIN),
    // ---- M2: billing, payments, cashbook ----
    /** Society-wide invoices, dues, payments and dashboard. Residents use the *_OWN variants. */
    BILLING_READ(APARTMENT_ADMIN, TREASURER),
    /** Residents' own invoices, dues and payments (row-level filter applied in services). */
    BILLING_READ_OWN(APARTMENT_ADMIN, TREASURER, RESIDENT),
    /** Billing configuration (rules) is society configuration: admin only (spec §2 roles). */
    BILLING_RULES_WRITE(APARTMENT_ADMIN),
    INVOICE_GENERATE(APARTMENT_ADMIN, TREASURER),
    /** Corrections to issued invoices require administrator approval. */
    INVOICE_ADJUST(APARTMENT_ADMIN),
    PAYMENT_RECORD(APARTMENT_ADMIN, TREASURER),
    PAYMENT_CONFIRM(APARTMENT_ADMIN, TREASURER),
    PAYMENT_REVERSE(APARTMENT_ADMIN),
    ACCOUNTS_READ(APARTMENT_ADMIN, TREASURER),
    ACCOUNTS_WRITE(APARTMENT_ADMIN),
    ACCOUNT_TRANSFER(APARTMENT_ADMIN, TREASURER),
    // ---- M3: online payments, receipts, refunds, settlements, reconciliation ----
    /** Start an online payment. Residents only for their own flats (row-level filter in the service). */
    PAYMENT_ORDER_CREATE(APARTMENT_ADMIN, TREASURER, RESIDENT),
    /** Refunds send society money back through the provider: administrator only. */
    PAYMENT_REFUND(APARTMENT_ADMIN),
    /** Link the society to a provider merchant account (society configuration). */
    GATEWAY_CONFIGURE(APARTMENT_ADMIN),
    /** Settlements, bank statement import, matching and provider event review. */
    RECONCILE(APARTMENT_ADMIN, TREASURER),
    // ---- M4: expenses, water, statements, exports ----
    EXPENSE_READ(APARTMENT_ADMIN, TREASURER),
    /** Create/edit drafts, submit, attach evidence, manage vendors. */
    EXPENSE_WRITE(APARTMENT_ADMIN, TREASURER),
    /** Approve or reject submitted expenses (spec §2 roles: administrators approve). */
    EXPENSE_APPROVE(APARTMENT_ADMIN),
    EXPENSE_PAY(APARTMENT_ADMIN, TREASURER),
    /** Reverse an expense payment or void an approved, unpaid expense. */
    EXPENSE_CORRECT(APARTMENT_ADMIN),
    /** Expense categories are society configuration. */
    EXPENSE_CATEGORY_WRITE(APARTMENT_ADMIN),
    /** Water analytics; residents see approved deliveries only. */
    WATER_READ(APARTMENT_ADMIN, TREASURER, RESIDENT),
    /** Published statements, aggregate totals and approved expense details (residents: published only). */
    STATEMENT_READ(APARTMENT_ADMIN, TREASURER, RESIDENT),
    /** Preview and lock a month (draft for approval). */
    STATEMENT_PREPARE(APARTMENT_ADMIN, TREASURER),
    /** Publish to residents and reopen with a reason. */
    STATEMENT_PUBLISH(APARTMENT_ADMIN),
    /** Society-wide CSV/PDF exports (dues, expenses). */
    EXPORT(APARTMENT_ADMIN, TREASURER),
    // ---- M5: notices and reminders ----
    /** Published notices (residents see published ones only). */
    NOTICE_READ(APARTMENT_ADMIN, TREASURER, RESIDENT),
    /** Draft, publish and archive bilingual notices. */
    NOTICE_MANAGE(APARTMENT_ADMIN, TREASURER),
    /** Queue a dues reminder to a flat's billing-responsible member (never broadcast to others). */
    REMINDER_SEND(APARTMENT_ADMIN, TREASURER),
    /** Notification delivery log. */
    NOTIFICATION_LOG_READ(APARTMENT_ADMIN, TREASURER);

    private final Set<Role> roles;

    Permission(Role first, Role... rest) {
        this.roles = EnumSet.of(first, rest);
    }

    public boolean grantedToAny(Set<Role> held) {
        return held.stream().anyMatch(roles::contains);
    }

    public Set<Role> roles() {
        return EnumSet.copyOf(roles);
    }
}
