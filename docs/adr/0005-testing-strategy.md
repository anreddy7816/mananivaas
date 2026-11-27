# ADR-0005: Testing strategy and database for tests

Status: Accepted — 2026-11-27

## Decision
* Unit tests: `*Test.java` via Surefire. Integration tests: `*IT.java` via Failsafe, always on real
  PostgreSQL (never H2) so constraints, composite FKs and locking behave as in production.
* Database selection in `AbstractIntegrationTest`:
  1. If `TEST_DATABASE_URL` (plus optional `TEST_DATABASE_USERNAME`/`PASSWORD`) is set, use it.
     The schema is reset by Flyway `clean` + `migrate` once per JVM.
  2. Otherwise start `postgres:16-alpine` with Testcontainers (CI default).
* Tables are truncated between tests (except Flyway history).
* Frontend: Vitest + Testing Library for components and i18n key parity; Playwright for E2E.
* `mvnw verify` and `npm test`/`npm run build` are the gates in CI.

## Consequences
Developers without Docker can still run integration tests against a local PostgreSQL. The test
database is destructive — never point `TEST_DATABASE_URL` at a database holding real data.
