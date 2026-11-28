# ADR-0015: Separate database logins (owner vs runtime role)

Status: Accepted — 2026-11-28. Closes security review item E (`docs/security-review-m6.md`).

## Context
The application connected as the schema owner: a SQL-injection bug or a compromised server could drop tables, alter
the schema, truncate the cashbook or rewrite the audit log.

## Decision
* **Three logins** (`infra/db/roles.sql`):
  - `myapartment_owner` owns the schema and is used only by Flyway (`DATABASE_MIGRATION_USERNAME`/`_PASSWORD`).
  - `myapartment_app`, the running application (`DATABASE_USERNAME`, `DATABASE_APP_ROLE`): SELECT/INSERT/UPDATE/DELETE
    on rows only; no DDL, no TRUNCATE, no access to `flyway_schema_history`.
  - `myapartment_backup`, read-only (`pg_read_all_data`) for `pg_dump`.
* **Insert-only history:** the runtime role has no UPDATE/DELETE on `audit_events` and `cashbook_entries`; corrections
  are new rows, as the code already does. The cashbook's append-only trigger stays as a second layer (it also stops
  the owner).
* **Grants follow the schema:** a Flyway `afterMigrate.sql` callback re-applies the runtime role's privileges after
  every migration, so new tables are covered without remembering to add grants. It refuses to run if the role is
  missing or equals the migration login. Empty `DATABASE_APP_ROLE` skips it (local dev with one login).
* **Startup check:** outside the dev profile the backend logs a warning if its login can still change the schema.
* **Tests run as the runtime role:** every integration test connects as a restricted role while Flyway migrates as the
  owner, so a missing privilege or a write to an insert-only table fails a test, not production. This found a real
  bug: bank reconciliation took `SELECT … FOR SHARE` row locks on cashbook entries, which PostgreSQL only allows with
  UPDATE privilege. The lock was unnecessary (entries are immutable; a unique constraint prevents double matching)
  and was removed.

## Consequences
* Staging/production need the roles created once (`infra/db/roles.sql`; the staging compose does it on first start).
* An existing single-login database is converted with `REASSIGN OWNED BY <old> TO myapartment_owner` before switching.
* Rehearsed locally: `roles.sql` on a fresh database, jar started with separate logins, migrations, demo seed, sign-in
  and staff screens all worked as the runtime role.
