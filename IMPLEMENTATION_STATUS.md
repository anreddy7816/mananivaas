# Implementation status

Last updated: 2026-11-28 (M4). Legend: ✅ done and tested · 🟡 partial · ⬜ not started.

## Verified results (executed on the authoring machine, 2026-11-28)

| Check | Command | Result |
|---|---|---|
| Backend unit tests | `./mvnw verify` (Surefire) | **68 passed**, 0 failed (incl. receipt and statement PDF rendering, bank statement parser, mock signature) |
| Backend integration tests (real PostgreSQL 18 local, `TEST_DATABASE_URL`) | `./mvnw verify` (Failsafe) | **78 passed**, 0 failed (incl. `StatementIT` exit gate, `ExpensesIT` 6, `OnlinePaymentsIT` 19, `BankReconciliationIT` 3) |
| Backend app start (dev profile, demo seed incl. M2–M4) on an empty DB | `java -jar target/*.jar` | Started; health UP; dashboard via curl = ₹1,25,000 billed / ₹1,10,000 collected / ₹15,000 due; last-month preview: 10 tankers, 1,20,000 L, ₹28,000, ₹0.2333/L, expenses ₹87,500, books balance |
| OpenAPI export | `GET /v3/api-docs` → `docs/openapi.json` | 96 paths (M1–M4) |
| Frontend typecheck | `npm run typecheck` | clean |
| Frontend unit tests | `npm test` | **23 passed** |
| Frontend production build | `npm run build` | OK (main 595 kB / 179 kB gzip; staff, payment, expense and statement screens lazy-loaded, 0.6–4.3 kB gzip each) |
| E2E (Playwright, Chromium, 360px + desktop) against live backend + dev seed | `npm run e2e` | **24 passed** (M1–M4). One M4 test failed once on the first run after a cold Vite start and passed on every later run (full suite again 24/24; M4 spec repeated 3× per viewport 18/18) |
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

## M3 — Mock provider, receipts, refunds, settlements, reconciliation
- ✅ Schema `V3__online_payments_receipts_reconciliation.sql`: gateway_accounts (trusted merchant → tenant map, secret reference only),
  payment_orders, payment_reversals, receipts, webhook_events (unique per provider event id), settlements + items (each capture/refund
  settled once), bank_imports, bank_statement_lines (fingerprint-unique), reconciliation_matches (entry matched once); composite tenant FKs
- ✅ `PaymentProvider` port + **mock adapter only** (own HMAC signature scheme, replay window); no real provider contract invented (ADR-0006)
- ✅ Payment orders: server quote (browser never adds money), server-fixed amount, Idempotency-Key with request hash (409 on reuse),
  provider called outside DB transactions, resident scoping (404 for neighbours)
- ✅ Webhooks: raw-body signature verification (401, never stored), durable event store, dedupe, SKIP LOCKED processing, exponential
  retry + dead letter, NEEDS_REVIEW for amount/merchant/order/provider-state mismatches; browser redirect never marks paid
- ✅ Capture → payment + allocations + clearing-account cashbook receipt + receipt + audit in one transaction; double capture → advance credit;
  out-of-order (failure after capture ignored, capture after failure wins); missed-webhook recovery job via `fetchOrder`
- ✅ Refunds (admin, partial/full, reserved while pending, credit first then newest invoice), chargebacks, manual reversals recorded
- ✅ Receipts: tenant-scoped `RCP-` numbers for manual and online payments, status follows refunds/reversals, bilingual A5 PDF with
  correctly shaped Telugu (HarfBuzz via JDK + embedded Noto fonts, ADR-0008, visually checked), outbox-delivered email notification
- ✅ Settlements: fetched server-side, recorded only if net = gross − fees − refunds and lines map to known unsettled items; fee as expense,
  net clearing → bank as internal movement; otherwise DISCREPANCY (no money moved) + recheck
- ✅ Bank statement CSV import with explicit column mapping (credit/debit or signed), preview writes no lines, all-or-nothing commit,
  duplicate file/line detection, match suggestions (amount ± 5 days, reference), ambiguity flagged, authorized multi-entry matching, ignore with reason
- ✅ Dashboard reconciliation warnings (unmatched lines, settlement discrepancies, events needing review, stale orders, pending refunds), clearing balance
- ✅ UI (en-IN + te-IN): resident Pay now → pay screen (quote + allocation) → mock checkout → server-confirmed pending/success/failure page,
  receipt downloads (resident + staff), admin refunds, gateway setup in billing settings, reconciliation page (import, matching, settlements, events)
- ✅ Dev seed: clearing account + mock gateway link for Green View (fictional)

## M4 — Expenses, approvals, tankers, statements, exports
- ✅ **Exit gate (spec §3 demo) verified by `StatementIT`:** 50 flats × ₹2,500, 44 paid = ₹1,10,000, six owe ₹15,000; opening ₹65,000;
  paid expenses ₹87,500 incl. 10 tankers × 12,000 L × ₹2,800 = ₹28,000 (₹0.2333/L); **closing ₹87,500**; category totals = expenses paid
- ✅ Schema `V4__expenses_water_statements.sql`: vendors, bilingual expense categories (defaults for existing and new societies),
  expenses, expense payments, tanker deliveries (litres > 0, supplier required), private attachments (+ content table), monthly statements
  with versions (one current version per month), expense maker-checker setting (default on)
- ✅ Expense workflow: draft → submitted → approved → partially paid / paid, or rejected; drafts-only edits with optimistic locking;
  no self-approval with maker-checker; approval and payment separate; Idempotency-Key on payments; account/method match; balance check;
  corrections by payment reversal (cashbook reversal entry) and void with reason; every step audited
- ✅ Water: tanker details required for water categories; unit price derived (amount ÷ litres, 4 dp); analytics count approved tankers only;
  weighted ₹/litre = total cost ÷ total litres; per-supplier breakdown; residents see approved deliveries
- ✅ Evidence: PDF/JPEG/PNG detected from magic bytes, ≤ 2 MB, SHA-256, private by default; only admins share with residents;
  residents download only shared evidence of expenses in a published statement; `nosniff`, `no-store`
- ✅ Statements: preview (no writes) → lock a completed month as a new version (warnings must be acknowledged) → publish (admin) →
  reopen with reason (admin), prior versions kept; per-account and consolidated identities checked; internal movements excluded;
  pending dues and approved unpaid expenses disclosed; **period locks** refuse back-dated postings in locked months (ADR-0009)
- ✅ Exports: statement PDF (Telugu shaping checked visually, paginated, footer with scope/version/time) and CSV; dues and expenses CSV/PDF
  for staff with formula-injection escaping, UTF-8 BOM, scope, currency, report version; exports audited
- ✅ Dashboard: expenses paid this month, approved-but-unpaid commitments, expenses awaiting approval
- ✅ UI (en-IN + te-IN): expenses (screen 9: register, drafts with vendor/tanker fields, evidence, approve/reject/pay/reverse/void, export),
  water (screen 6), statements (screen 10: preview/lock/publish/reopen/download), resident society expenses (screen 5), dues export,
  maker-checker settings
- ✅ Dev seed: last month ₹87,500 of fictional paid expenses incl. 10 tankers; this month one approved-unpaid and one awaiting approval

## M5–M8
- ⬜ M5 notices and reminders, PWA shell, accessibility audit (axe), full spec §10 E2E scenario, bundle splitting
- ⬜ M6–M8 owner-gated (provider approval, security review, backup drill, staging, pilot)

## Known limitations / defects
- Rate limiter and invitation delivery are single-instance/in-process; email is sent after commit without an outbox
  retry (failed sends are marked `FAILED`; admin can resend). Outbox table exists for later use.
- Mobile-only members cannot activate until an SMS/WhatsApp provider is approved (P1).
- Import treats existing flats as errors (onboarding of new flats only); adding members to existing flats is via the Members UI/API.
- Manual payment reversal is full only; online payments support partial refunds. Undoing a confirmed reconciliation match is not built yet.
- Mock gateway state is in memory (lost on backend restart); orders created before a restart cannot complete checkout. Dev/test only.
- Receipt PDFs are rendered on demand (no stored copy / object storage yet). Telugu receipt labels need native review.
- Bank charges found in reconciliation are closed with an explanation; booking them is a separate manual expense (no one-click link yet).
- No malware scanner is integrated: attachments stay `NOT_SCANNED` (type/size checks only). Content is stored in PostgreSQL until object storage exists.
- Redaction of shared evidence is manual (an admin uploads a redacted copy and shares that file).
- Statement disclosures (pending dues, unpaid expenses) are "as at" preparation time, not reconstructed as of month end.
- A manual-payment confirmation racing with a statement lock is not serialized by a row lock (narrow window); lock and expense payments
  are serialized via the society's account lock.
- The dev seed's previous month includes cash and M2 payments, so its statement differs from the spec demo figures (verified by `StatementIT`).
- Webhook endpoint relies on the reverse proxy for rate limiting; a real adapter must add per-merchant secrets from a secret manager.
- Reconciliation job checks open orders for 2 days, then expires them; payments captured later need provider-side investigation.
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
