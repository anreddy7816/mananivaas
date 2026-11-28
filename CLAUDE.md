# CLAUDE.md

Spec: `Apartment_SaaS_Claude_Code_Spec.md` (source of truth). Plan: `docs/IMPLEMENTATION_PLAN.md`. ADRs: `docs/adr/`.
Progress checklist: `IMPLEMENTATION_STATUS.md` — update it when a milestone item changes.

## Commands

```bash
# backend (JDK >= 21; on this machine: export JAVA_HOME="/c/Program Files/Java/jdk-22")
cd backend && ./mvnw verify                      # unit + integration (Testcontainers)
TEST_DATABASE_URL=jdbc:postgresql://localhost:5433/myapartment_test TEST_DATABASE_USERNAME=postgres ./mvnw verify  # local PG, wiped
SPRING_PROFILES_ACTIVE=dev DATABASE_URL=... ./mvnw spring-boot:run

# frontend
cd frontend && npm run typecheck && npm test && npm run build
npm run e2e                                       # needs backend on :8080 with dev seed and AUTH_RATE_LIMIT_PER_MINUTE=1000
```

## Invariants (do not break)

* **Tenant isolation**: tenant entities extend `TenantEntity`; their repositories extend `TenantRepository`
  (never `JpaRepository`/`CrudRepository`) and only expose `...ByApartmentIdAnd...` finders. `SchemaIT` enforces this.
  Child tables use composite FKs `(apartment_id, parent_id)`.
* Every tenant endpoint lives under `/api/v1/apartments/{apartmentId}` and calls `TenantAccess.require(apartmentId, Permission.X)`.
  Foreign/unknown tenant or object → 404; known member lacking permission → 403. Roles are read from the DB per request.
* Role matrix lives only in `Permission` (documented in `docs/role-matrix.md`).
* Money: `BigDecimal` / `NUMERIC(19,2)`, INR, `HALF_UP`; serialized as JSON **strings**. Never float/double. Frontend never does arithmetic on money.
* Financial and role changes are audited in the same transaction (`AuditService`, MANDATORY propagation).
* Side effects (email) only after commit (`AfterCommit`). Never log tokens, passwords, PII or bank details.
* Errors: RFC 9457 problem details with stable `code`, `errors[]`, `correlationId`; no stack traces.
* Admin-supplied identifiers are never attached to an existing user (account-takeover guard in `UserDirectory`).
* Imports: preview never writes domain rows; commit re-validates and is all-or-nothing.
* Schema changes only via new Flyway migrations (`V{n}__*.sql`); never edit an applied migration. The app runs as a restricted
  role (ADR-0015): no DDL/TRUNCATE, `audit_events`/`cashbook_entries` insert-only (also no `SELECT … FOR UPDATE/SHARE` on
  them); grants come from `afterMigrate.sql`. Integration tests connect as that role; use `admin()` only for test housekeeping.
* No real payment provider, production credentials, deployment or real money without owner approval. Mock adapters only
  (`MockPaymentProvider`, `app.payments.mock.enabled` in dev/test). Only a verified provider event (webhook or server fetch)
  marks money received; never a browser redirect. Call providers outside DB transactions.
* Webhooks: verify signature first (never store unverified), resolve tenant only via `gateway_accounts`, store once per
  provider event id, process idempotently; mismatches go to NEEDS_REVIEW with no money effect.
* Receipts are issued in the same transaction as confirmation/capture; PDFs use the embedded Noto fonts via `ShapedTextWriter`.
* Expenses: approval and payment are separate; no self-approval when `expenseMakerChecker` is on; corrections are reversals/voids.
* Statements come only from the cashbook; locked/published months refuse back-dated cash movements (`PeriodLocks`): new posting
  paths must call `requireOpen` (user-entered dates) or `openDate` (provider events). Residents see published versions only.
* Attachments: type from magic bytes, private by default; malware-scanned by ClamAV (ADR-0013) and served only when CLEAN
  while `app.attachments.scan.mode=clamd` (default; `none` only in dev/test); scan status is written only by `AttachmentScanJobs`; residents only get RESIDENTS files of expenses in a published statement.
* Razorpay: built only from its public docs (ADR-0011); credentials per society from config/secret file keyed by `acc_...`,
  never the DB; test keys only unless `live-approved`; new provider links need platform verification. `SecuritySweepIT`
  must stay green (every tenant route 404 for other societies, 401 without token).
* Admin MFA (ADR-0012): admin/treasurer tenant routes and every platform route require a session with the `mfa` claim when
  `app.mfa.enforced` (default true; off only in dev/test). New platform routes use `PlatformAdminGuard`. TOTP secrets are
  AES-GCM encrypted (`SecretBox`); never log codes, secrets or challenge tokens.
* Rate limits (ADR-0014): use `RateLimiter.check` (shared PostgreSQL counters, hashed keys, own auto-commit pool); client IP
  comes from `request.getRemoteAddr()` after Tomcat RemoteIpValve (trusted proxies only); never parse X-Forwarded-For yourself.
* Notifications go through `notification_jobs` with a dedupe key; reminders only to the flat's billing-responsible member (no
  public shaming) and honour opt-out. The service worker never caches `/api`.
* No resident PII in seed data; demo seed runs only in profile `dev`.
* UI strings only in `frontend/src/i18n/*.json`; en-IN and te-IN must have identical keys (test enforces).
  Access token stays in memory; refresh token is an HttpOnly cookie.
