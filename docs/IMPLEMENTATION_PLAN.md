# MyApartment — implementation plan

Source of truth: `Apartment_SaaS_Claude_Code_Spec.md` (v1.0, 27 Nov 2026). This plan sequences the
spec's milestones into verifiable increments. Each milestone has an exit gate that must be met by
executed tests before the next starts. Progress is tracked in `/IMPLEMENTATION_STATUS.md`.

## Shape of the system

* **Modular monolith** (ADR-0001): one Spring Boot app, packages per module
  (`identity`, `tenancy`, `membership`, `billing`, `payments`, `cashbook`, `expenses`, `water`,
  `reporting`, `notifications`, `subscription`, `audit`, plus `common`).
* **PostgreSQL** with Flyway; every tenant-owned row carries `apartment_id`; composite tenant FKs
  (ADR-0003).
* **React + TypeScript SPA** served same-origin behind a reverse proxy (`/api` proxied).
* **Auth**: short-lived JWT access token in memory + rotated, hashed refresh token in an
  HttpOnly cookie (ADR-0004).
* **Payments**: `PaymentProvider` port with a mock adapter only, until a provider is approved
  (ADR-0006).

## Milestones

| Milestone | Scope | Exit gate (executed) |
|---|---|---|
| **M0** | Repo layout, ADRs, pinned versions, Maven wrapper, Docker Compose (db, mailpit, backend, frontend), CI workflow, README, CLAUDE.md, error model, correlation IDs, health endpoint | `mvnw verify` green, `npm run build`/`test` green, compose file validated where Docker exists |
| **M1** | Users, login/refresh/logout, invite accept, password reset, `/me`, platform admin (create/suspend society), memberships + roles, blocks, flats, flat members, CSV/XLSX import with preview/validation/duplicates/error file/transactional commit, opening arrears capture, audit log, rate limiting, minimal UI (login, society selector, flats, members, import, settings, platform) in EN/TE | Cross-tenant and role tests pass on real PostgreSQL; Flyway clean install test passes |
| **M2** | Billing rules (fixed first), invoice preview/generate (idempotent, unique per flat/period/type), adjustments, dues view, manual payments with evidence + confirmation, allocations (oldest first, advance credit), financial accounts with opening balances, append-only cashbook | 50-flat fixture reconciles to hand-calculated totals; concurrent generation test |
| **M3** | `PaymentProvider` mock, payment orders, webhook signature verification + durable event store, idempotency keys, receipts (tenant-scoped numbering, localized PDF), reversals/refunds, settlements, bank CSV import + matching | Duplicate/out-of-order webhook, tampered signature/amount/merchant, concurrent payment tests pass |
| **M4** | Vendors, categories, expenses workflow with maker-checker, expense payments, tanker deliveries + water summary, monthly statements (preview/lock/publish/reopen, versions), CSV/PDF exports with formula-injection escaping and Telugu fonts | Spec demo balances (opening ₹65,000 → closing ₹87,500) verified |
| **M5** | Ten primary screens + supporting pages, full EN/TE, PWA shell, accessibility, Playwright E2E of spec §10 scenario | E2E + axe checks at 360px pass |
| **M6–M8** | Owner-gated: approved sandbox provider, security review, backup/restore drill, staging, pilot | Require owner approval — not started without it |

## Cross-cutting rules applied from M0

* RFC 9457 problem details with `code`, `errors[]`, `correlationId`; no stack traces.
* Pagination default 20, max 100, whitelisted sort.
* `@Version` optimistic locking on mutable records.
* Money: `BigDecimal` / `NUMERIC(19,2)`, INR only, `HALF_UP` for computed dues.
* UUID ids, `timestamptz` in UTC, local dates for billing periods (Asia/Kolkata).
* No unscoped `findById` on tenant data (enforced by an automated test, ADR-0003).
* Audit every role and financial change in the same transaction.

## Assumptions (provisional — see spec §13)

1. A user may hold several roles in one society; each role is a separate membership row
   (spec: unique tenant/user/role).
2. `SUPER_ADMIN` is a platform attribute on the user, not a tenant membership, and grants no
   tenant data access.
3. Identity is verified by possession of an emailed single-use invitation token. Mobile-only
   invitees cannot activate until an SMS/WhatsApp provider is approved (P1); the admin sees them as
   "delivery pending".
4. Opening arrears captured during onboarding are stored separately (`flat_opening_balances`) and
   will be converted into distinct `ARREARS` invoices in M2 — never mixed into monthly billing.
5. Opening bank/cash balances belong to `financial_accounts` (M2), not M1.
6. Unauthorized access to another tenant's objects returns **404** (no existence disclosure);
   a member lacking a permission inside their own tenant gets **403**.
