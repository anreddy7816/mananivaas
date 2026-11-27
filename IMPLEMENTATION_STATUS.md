# Implementation status

Last updated: 2026-11-27. Legend: ✅ done and tested · 🟡 partial · ⬜ not started.

## Verified results (executed on the authoring machine, 2026-11-27)

| Check | Command | Result |
|---|---|---|
| Backend unit tests | `./mvnw verify` (Surefire) | **38 passed**, 0 failed |
| Backend integration tests (real PostgreSQL 18 local, `TEST_DATABASE_URL`) | `./mvnw verify` (Failsafe) | **33 passed**, 0 failed |
| Backend app start (dev profile, demo seed) | `java -jar target/*.jar` | Started; health UP; login → `/me` → flats verified with curl |
| Frontend typecheck | `npm run typecheck` | clean |
| Frontend unit tests | `npm test` | **11 passed** |
| Frontend production build | `npm run build` | OK (515 kB JS / 158 kB gzip — code-splitting planned) |
| E2E (Playwright, Chromium, 360px + desktop) against live backend | `npm run e2e` | **6 passed** |
| Docker Compose / Testcontainers | — | **Not executed**: Docker is not installed on this machine. Dockerfiles, compose and CI are untested. |

Environment notes: JDK 22 used locally to compile Java 21 bytecode (no JDK 21 installed); PostgreSQL 18 on
port 5433 used for integration tests (CI uses Testcontainers `postgres:16-alpine`).

## M0 — Foundation
- ✅ Monorepo layout, implementation plan, ADRs 0001–0007
- ✅ Pinned versions (Spring Boot 3.5.16, Java 21 target; React 19.3, Vite 8.4, TS 7.0, exact npm pins + lockfile)
- ✅ Maven wrapper, RFC 9457 errors, correlation IDs, pagination limits, optimistic locking, decimal-as-string JSON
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
- ✅ UI: login (language toggle), forgot/reset password, accept invite, society selector, resident home (own flats only),
  flats, members, import, settings, audit, platform — English and Telugu
- ⬜ Opening bank/cash balances (moved to M2 with `financial_accounts`)

## M2–M8
- ⬜ M2 billing rules, invoices, dues, manual payments, allocations, cashbook (arrears → ARREARS invoices)
- ⬜ M3 mock payment provider, webhooks, idempotency keys, receipts (Telugu PDF), reversals, settlements, bank import
- ⬜ M4 expenses + maker-checker, tankers/water analytics, monthly statements, exports
- ⬜ M5 remaining primary screens, PWA shell, accessibility audit (axe), full spec §10 E2E
- ⬜ M6–M8 owner-gated (provider approval, security review, backup drill, staging, pilot)

## Known limitations / defects
- Rate limiter and invitation delivery are single-instance/in-process; email is sent after commit without an outbox
  retry (failed sends are marked `FAILED`; admin can resend). Outbox table exists for M2+.
- Mobile-only members cannot activate until an SMS/WhatsApp provider is approved (P1).
- Import treats existing flats as errors (onboarding of new flats only); adding members to existing flats is via the Members UI/API.
- Resident home shows flats only; dues/payments arrive in M2/M3 (no placeholder figures shown, per spec).
- Telugu strings are machine-authored drafts and **need native-speaker review** (spec §9).
- Frontend bundle is a single 158 kB-gzip chunk; route-level code splitting planned in M5.
- Accessibility: labelled fields, focus styles, 44px targets, skip link implemented; no automated axe audit yet.

## Decisions awaiting owner confirmation (spec §13)
Product/legal name; payment provider and settlement model; billing responsibility/partial/advance/late-fee rules;
expense approval config; hosting/domain; retention and consent; Telugu terminology; Spring Boot 3.5 vs 4.x
support window (3.5.16 used per spec; confirm support status).
