# Implementation status

Last updated: 2026-11-28. Legend: ✅ done and tested · 🟡 partial · ⬜ not started.

## Verified results (executed on the authoring machine, 2026-11-28)

| Check | Command | Result |
|---|---|---|
| Backend unit tests | `./mvnw verify` (Surefire) | **57 passed**, 0 failed |
| Backend integration tests (real PostgreSQL 18 local, `TEST_DATABASE_URL`) | `./mvnw verify` (Failsafe) | **49 passed**, 0 failed (incl. 50-flat reconciliation, concurrent generation, `PaymentsIT`) |
| Backend app start (dev profile, demo seed incl. M2) on an empty DB | `java -jar target/*.jar` | Started; health UP; dashboard via curl = ₹1,25,000 billed / ₹1,10,000 collected / ₹15,000 due |
| OpenAPI export | `GET /v3/api-docs` → `docs/openapi.json` | 44 paths (M1 + M2) |
| Frontend typecheck | `npm run typecheck` | clean |
| Frontend unit tests | `npm test` | **18 passed** |
| Frontend production build | `npm run build` | OK (main 550 kB / 168 kB gzip; staff billing screens lazy-loaded, 1–3 kB gzip each) |
| E2E (Playwright, Chromium, 360px + desktop) against live backend + dev seed | `npm run e2e` | **12 passed** (M1 smoke + M2 billing) |
| Docker Compose / Testcontainers | — | **Not executed**: Docker is not installed on this machine. Dockerfiles, compose and CI are untested. |

Environment notes: JDK 22 used locally to compile Java 21 bytecode (no JDK 21 installed); PostgreSQL 18 on
port 5433 used for integration tests (CI uses Testcontainers `postgres:16-alpine`).

## M0 — Foundation
- ✅ Monorepo layout, implementation plan, ADRs 0001–0007
- ✅ Pinned versions (Spring Boot 3.5.16, Java 21 target; React 19.3, Vite 8.4, TS 7.0, exact npm pins + lockfile)
- ✅ Maven wrapper, RFC 9457 errors, correlation IDs, pagination limits, optimistic locking, decimal-as-string JSON
- ✅ Git: initial commit, `.gitattributes` (LF; `mvnw.cmd` CRLF)
- 🟡 Docker Compose (db, mailpit, backend, frontend) + Dockerfiles — written, **not run** (no Docker locally)
- 🟡 CI workflow (backend verify, frontend typecheck/test/build, npm audit, dependency review) — written, not yet run on GitHub
- ✅ README, CLAUDE.md, OpenAPI exported (`docs/openapi.json`; live at `/v3/api-docs` when enabled)

## M1 — Identity, tenancy, roles, onboarding
- ✅ Login (email/mobile), refresh rotation + reuse detection, logout, password reset, invite acceptance
- ✅ `/me`, language preference persisted per user
- ✅ Platform admin: onboard society + first admin invitation, suspend/reactivate (read-only when suspended)
- ✅ Memberships (multi-role, multi-society), invitations (email; mobile = NO_PROVIDER until P1), revoke, last-admin guard
- ✅ Blocks, flats, effective-dated flat occupancy, single billing-responsible occupant per flat
- ✅ CSV/XLSX import: preview, row/file validation, in-file and DB duplicate detection, error CSV, transactional commit,
  double-commit and identical-file protection, concurrent-commit safety, opening arrears stored separately
- ✅ Audit log + admin audit API
- ✅ Cross-tenant, role, resident-scoping, token-tampering, rate-limit, upload-safety tests
- ✅ UI: login (language toggle), forgot/reset password, accept invite, society selector, resident home,
  flats, members, import, settings, audit, platform — English and Telugu

## M2 — Billing, dues, manual payments, cashbook
- ✅ Schema `V2__billing_payments_cashbook.sql` (composite tenant FKs, money `NUMERIC(19,2)`, check constraints,
  append-only cashbook trigger, unique invoice per flat/period/type, unique non-rejected payment reference)
- ✅ Effective-dated billing rules (fixed and per-sq-ft), never edited; invoices keep a rule snapshot; late fees locked off
- ✅ Invoice preview (writes nothing) and generation: idempotency key required, re-runs safe, concurrent runs create each invoice once
- ✅ Opening arrears → separate `ARREARS` invoices, each balance converted exactly once
- ✅ Audited invoice adjustments (admin only); original total never changes; credit cannot exceed outstanding
- ✅ Dues view (current, arrears, outstanding, advance credit, age, status; residents see own flats only)
- ✅ Manual payments: reference/evidence rules, account/method match, duplicate reference detection, idempotent recording,
  server allocation preview (oldest first, remainder as advance), explicit allocations, confirm / reject / reverse,
  optional maker-checker (`paymentMakerChecker` setting), apply advance credit
- ✅ Financial accounts with opening balances (baseline, never income), transfers, append-only cashbook, balances from ledger only
- ✅ Dashboard (screen 7) computed from invoices, payments and cashbook
- ✅ Tests: `BillingLogicTest`, `AllocationPlannerTest`, `ReconciliationIT` (50-flat exit gate), `PaymentsIT`
  (lifecycle, credit, references, idempotency, maker-checker, adjustments, arrears, transfers, append-only, resident scope, cross-tenant 404)
- ✅ UI (en-IN + te-IN): dashboard, dues + invoice generation + manual payment, payments register, invoices + detail +
  adjustments, bank & cash (cashbook, transfers, accounts), billing settings (rules, arrears), resident home with real dues,
  resident payment history
- ✅ Dev demo seed extends to M2 (fictional; spec §3 figures)

## M3–M8
- ⬜ M3 mock payment provider, webhooks, receipts (Telugu PDF), settlements, bank statement import / reconciliation
- ⬜ M4 expenses + maker-checker, tankers/water analytics, monthly statements, exports
- ⬜ M5 remaining primary screens (resident pay, expenses, notices), PWA shell, accessibility audit (axe), full spec §10 E2E
- ⬜ M6–M8 owner-gated (provider approval, security review, backup drill, staging, pilot)

## Known limitations / defects
- Rate limiter and invitation delivery are single-instance/in-process; email is sent after commit without an outbox
  retry (failed sends are marked `FAILED`; admin can resend). Outbox table exists for later use.
- Mobile-only members cannot activate until an SMS/WhatsApp provider is approved (P1).
- Import treats existing flats as errors (onboarding of new flats only); adding members to existing flats is via the Members UI/API.
- Payment reversal is full only (no partial reversal); receipts/receipt numbers and PDFs arrive in M3.
- The demo seed runs only on an empty database: an existing dev DB seeded before M2 gets the V2 schema but no M2 demo
  data (recreate the dev DB to see it).
- Staff who are also residents of a large society: resident home looks up own flats in the first 50 dues rows.
- Telugu strings are machine-authored drafts and **need native-speaker review** (spec §9).
- Main JS chunk 168 kB gzip (mostly both locale bundles); further splitting planned in M5.
- Accessibility: labelled fields, focus styles, 44px targets, skip link, text (not colour-only) statuses; no automated axe audit yet.

## Decisions awaiting owner confirmation (spec §13)
Product/legal name; payment provider and settlement model; billing responsibility/partial/advance/late-fee rules
(M2 defaults: oldest-first allocation, advance credit kept, late fees off, maker-checker off by default);
expense approval config; hosting/domain; retention and consent; Telugu terminology; Spring Boot 3.5 vs 4.x
support window (3.5.16 used per spec; confirm support status).
