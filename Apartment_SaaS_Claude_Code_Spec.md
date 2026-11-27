# MyApartment — product and engineering specification
Version 1.0 | 27 November 2026 | Working name, not trademark-cleared

## 0. Instructions for Claude Code
Act as a senior full-stack engineer. Build a runnable, tested repository, not merely sample snippets. Read this entire specification before editing. Inspect existing files; preserve unrelated work. If starting fresh, create a monorepo. First produce an implementation plan and ADRs (architecture decision records), then implement milestones independently, running tests after each. Document assumptions and unresolved decisions. Do not claim tests passed unless executed. Never invent gateway API contracts or use production credentials. Use sandbox/mock adapters until provider documentation and merchant approval are available. Do not deploy or initiate real payments without owner approval. Keep a progress checklist in IMPLEMENTATION_STATUS.md and a concise CLAUDE.md with build commands and invariants. Prefer simple maintainable code over speculative microservices.

## 1. Product vision and business
Financial-first apartment management SaaS for Indian communities with 20–200 flats, initially Guntur and Vijayawada. Pilot: 50 flats, example monthly dues ₹2,500, expected monthly billing ₹125,000. Replace payment screenshots, calls, spreadsheets and paper bills with verified payment records, receipts, expense evidence and monthly statements. English and Telugu from day one. Design for 1,000 communities, initially assume 50–100 flats each (50,000–100,000 flats); validate load rather than promising capacity. No advertising or sale of resident data. Society money must settle to its own approved account; SaaS subscription revenue is separate.

### Competitive evidence and hypotheses
Market references checked 27 November 2026; vendor claims are not independent tests. Do not code competitor claims as requirements.

| Vendor | Billing/accounting | Other scope | Pricing evidence | Telugu |
|---|---|---|---|---|
| MyGate | Advertised billing, accounting, reports | Gate, helpdesk, amenities | Obtain quote | Full resident/admin Telugu not verified |
| NoBrokerHood | Billing/accounting reported | Gate, staff, amenities | Obtain quote | Full resident/admin Telugu not verified |
| ADDA | Advertised billing/accounting | Communication, gate, community ERP | Obtain quote | Full Telugu not verified |
| Societly | Billing, collection, accounts | Broad operations, import/export | Advertised free up to 25 units; Growth ₹15/unit/month; Pro ₹25/unit/month, excluding GST | Advertises 14 languages and content translation; confirm full Telugu UI in demo |
| Proposed product | Focused billing, cashbook and evidence | Tankers, notices, bilingual workflows | Proposed tiers below | Full English/Telugu UI and financial documents |

Sources: https://mygate.com/apartment-management-system/ ; https://mygate.com/offerings/ ; https://ind.adda.io/ ; https://www.nobrokerhood.com/ ; https://societly.co/ ; https://societly.co/apartment-management-software ; secondary comparison https://appadvisor.in/blogs/apartment-housing-society-management-software-india .
Accounting, import/export, local languages and transparency already exist in competing products. Differentiation is a hypothesis: quicker small-building onboarding, low-friction mobile payments, clear bilingual expense evidence, water procurement analytics, predictable pricing and local assistance. No claim that competitors lack tanker workflows. Obtain demos and written quotes for 50/100 flats, check Telugu resident/admin/receipt coverage, export, support and payment fees. Interview at least 10 committees and 10 residents before expanding; collect actual pain points rather than inventing review findings.

### Proposed pricing (validate with paid pilots)
| Flats | Monthly INR | Annual INR |
|---|---:|---:|
| 1–25 | 0 | 0 |
| 26–50 | 399 | 3999 |
| 51–100 | 699 | 6999 |
| 101–200 | 999 | 9999 |
| 201–500 | 1999 | 19999 |
| 501+ | quote | quote |
Free founder pilot for own apartment; free-tier limits on storage and messaging configurable. Explicitly disclose GST where applicable and external payment/messaging fees. Do not automatically debit subscriptions in MVP. At 1,000 communities with 150 free, 300 basic, 300 standard, 150 plus, 75 pro, 25 custom at ₹4,000: ₹729,175/month = ₹8,750,100/year at monthly rates before costs/taxes/discounts. Scenario only, not forecast. Track conversion, churn, support time, collection completion, reconciliation time and cost per apartment.

## 2. Scope and requirements
P0 pilot: authentication, tenant onboarding, flat/member import, recurring invoices, partial/advance/manual payments, sandbox online payments, verifiable receipts, expense recording/approval, water tanker data, reconciliation, published monthly cash statements, English/Telugu, basic notices/reminders, exports, audit and backups. P0 production gate: real gateway KYC, verified webhooks and settlement/reconciliation, security review and recovery drill. P1 after pilot: WhatsApp/SMS provider, QR deep link, subscriptions, complaints, advanced budgets and accounting exports. P2: native apps, gate/visitor, parking, amenities, attendance and hardware. Out of scope: storing card credentials, wallets, lending, full statutory accounting/GST filing, biometric collection. Do not imply cashbook is a statutory balance sheet.

### Roles and permissions
SUPER_ADMIN: onboard/suspend societies, manage plans, operational metadata; no default access to resident finances. APARTMENT_ADMIN: manage memberships, configuration, approve expenses/statements, view society records. TREASURER: invoice generation, record payments/expenses, reconcile, draft statements and exports. RESIDENT: access only assigned flats' invoices/payment records/receipts and published society aggregate reports, redacted expense evidence and notices. Users may belong to several societies; role is membership-specific. Owner/tenant responsibility and occupancy effective dates are configurable. Never expose defaulter names or phone numbers to other residents. Emergency support access requires explicit authorization, expiry and audit; no implicit impersonation.

### Core workflows and acceptance criteria
* Onboarding: create society, timezone Asia/Kolkata, flat codes, opening bank/cash balances and outstanding dues; import CSV/XLSX with preview, validation, duplicate detection and transactional commit; provide row-level error file. Invite members; verify identity before granting access. Migrated arrears are distinct from new monthly billing.
* Billing: configurable fixed or area-based amount (fixed first), due day, effective-dated rules, optional approved late fees default off. Preview, publish, notify. Unique invoice per tenant/flat/period/type; retry must not duplicate. Snapshot rule and responsible membership; no silently changing issued bills. Use credit/debit adjustments, not deletion.
* Payments: one or more invoice allocations, partial payments, oldest-first allocation with explicit preview, unallocated advance credit. Manual cash/UPI/bank transfer needs reference/evidence and authorized confirmation; screenshot alone is not proof. Track payment states separately from invoice states. Duplicate reference detection, reconciliation and reversal handling. Do not mark paid from browser redirect. Receipt only after verified capture or manual confirmation; mark reversed receipts clearly. Generate unique tenant-scoped receipt number and localized PDF.
* Expenses: category, payee/vendor, amount, date, account, method, reference, invoice attachment, notes. Draft -> submitted -> approved -> paid or rejected; approved expense and payment are separate events. Approval by a different person where configured; no self-approval if maker-checker enabled. Corrections via auditable reversal. Water tanker requires litres, unit price derived from amount/litres, supplier and delivery date. No double counting in dashboards.
* Reconciliation: CSV bank statement import with explicit column mapping, match amount/reference/date and flag ambiguity, unmatched items and duplicate imports; authorized manual allocation. Cash and bank tracked separately. Provider capture vs settlement distinguished; fees/refunds separately recorded; settlement amount must reconcile gross less fees/refunds. Do not claim arbitrary PhonePe QR transfers automatically reconcile without bank/provider data.
* Month end: opening + actual inflows − actual outflows = closing per account; pending dues and approved unpaid expenses separately disclosed. Internal account transfers excluded from consolidated income/expense. Preview, reconcile, lock, publish version; reopening requires reason, privileged approval and audit. Prior versions preserved. Resident visibility excludes unapproved/private attachments.
* Notices and reminders: publish localized notices, send due/overdue reminders on configurable schedule with opt-out where applicable, delivery log and deduplication. No public shaming. Email/in-app first; WhatsApp templates and provider opt-in later.
* Exports: authorized period/flat-scoped CSV and PDF; escape spreadsheet formula injection, embed Telugu-capable fonts in PDF, include timestamps, scope, currency and report version. Provide society data export and documented retention/deletion process.

## 3. UX — ten primary screens
Mobile-first PWA plus desktop admin sidebar; accessible contrast, keyboard navigation, labelled fields, clear errors, loading/empty/offline states, 44px touch targets, no sensitive offline caching. Language switch persists per user. Routes below are illustrative; use nested detail/dialog routes for supporting workflows.

| Screen / route | Role | Required content and actions |
|---|---|---|
| 1 /login | All | Mobile/email, secure login/invite flow, language, reset, society selector after login |
| 2 /resident/home | Resident | Flat selector, current dues, due date, arrears, pay now, notices, history/expenses links |
| 3 /resident/pay | Resident | Invoice breakdown, partial amount if permitted, allocation, hosted checkout, pending/success/failure confirmation from server |
| 4 /resident/payments | Resident | Filtered invoice/payment history, receipts, reversals, download |
| 5 /resident/expenses | Resident | Published period/category totals, approved expense details and redacted attachments |
| 6 /water | Resident/admin | Tanker count, litres, total cost, weighted ₹/litre, delivery log; write actions admin only |
| 7 /admin/dashboard | Admin/treasurer | Billed, collected against current invoices, arrears, cash/bank balances, expenses paid, unpaid commitments, reconciliation warnings, quick actions |
| 8 /admin/dues | Admin/treasurer | Flat search, status, age, invoice preview/generate, manual payment, reminder, export |
| 9 /admin/expenses | Admin/treasurer | Expense list and create/edit draft, vendor, amount, account, evidence, tanker fields, approval/payment actions |
| 10 /statements | All scoped | Period, opening, inflows, outflows, closing, unpaid items, reconciliation status, publish admin only, download |

Supporting screens required: society/flats/members/import, billing settings, bank/payment setup, reconciliation, notices, audit log, profile, platform admin. UI should not display fake live values; demo seed only in dev/test. Example consistent demo: 44 flats pay ₹2,500 = ₹110,000; six owe ₹15,000; opening ₹65,000; paid expenses ₹87,500; closing ₹87,500 assuming no other flows. Water sample 10 tankers × 12,000 L × ₹2,800/tanker = ₹28,000, included within expenses.

## 4. Technical architecture
Suggested defaults (owner may change): Java 21 LTS, supported Spring Boot 3.5.x patched release compatible with dependencies, Maven wrapper, Spring MVC/Security/Data JPA, Hibernate, Flyway, PostgreSQL 16+, MapStruct, Bean Validation, OpenAPI, JUnit 5/Testcontainers. React + TypeScript + Vite, React Router, TanStack Query, React Hook Form, schema validation, i18next, accessible CSS/component library, Vitest/Testing Library and Playwright. Pin compatible dependency versions; avoid unsupported releases. Modular monolith; no Kafka/Kubernetes initially. Modules: identity, tenancy, membership, billing, payments, cashbook, expenses, water, reporting, notifications, subscription, audit. REST JSON /api/v1. Docker Compose local DB, backend, frontend, optional object storage and email catcher. Production TLS reverse proxy, managed PostgreSQL, private object storage, secrets manager, monitoring. Use background jobs plus transactional outbox for reminders/webhooks; retry with backoff and dead-letter visibility. Distributed job lock or DB claim (SKIP LOCKED). Use same-origin deployment where feasible.

Repository:
```
/backend/src/main/java/com/myapartment/{identity,tenancy,billing,payments,expenses,cashbook,reporting,...}
/backend/src/main/resources/db/migration
/frontend/src/{features,components,api,i18n,routes}
/infra
/docs
/docker-compose.yml
/.env.example
/README.md
/CLAUDE.md
```
Use DTOs, services, repositories; never serialize entities directly. Transaction boundaries in services. API errors RFC 9457 problem details with stable error code, field errors and correlation ID, no stack trace. Pagination default 20 max 100, bounded filters, sort whitelist. Optimistic locking for mutable records. OpenAPI generated and contract tested. Money BigDecimal NUMERIC(19,2), INR only, no float; explicit rounding HALF_UP for calculated dues, minor units at gateway boundary. UUID identifiers; UTC timestamptz, local dates for billing; period first day of local month.

## 5. Database blueprint
Every tenant-owned table includes apartment_id NOT NULL, created_at, created_by where applicable. Use composite tenant foreign keys (apartment_id,id) referencing unique pairs even with globally unique UUIDs. Restrict tenant lookup at repository/service level and test cross-tenant access. Consider PostgreSQL RLS as defense-in-depth only if transaction-scoped tenant context and connection-pool safety are tested. No unscoped findById for tenant records. Index tenant + common filters; immutable financial records; FK restrict deletes.

| Table | Main fields / constraints |
|---|---|
| apartments | id, name, code unique, address, timezone, status, default_locale |
| users | id, normalized email/mobile unique where present, password_hash nullable for OTP, status, locale |
| memberships | tenant, user_id, role, status, unique tenant/user/role |
| blocks | tenant, code unique within tenant |
| flats | tenant, block_id, flat_code, area_sqft, active; unique tenant/block/code |
| flat_members | tenant, flat_id, membership_id, relationship, start/end date, billing_responsible |
| invitations | tenant, token_hash, intended identity, expiry, consumed_at |
| billing_rules | tenant, amount, fee_rule, due_day, effective_from/to, version |
| invoices | tenant, flat_id, period, type, number, issue/due date, total, status, rule_snapshot; unique tenant/flat/period/type for recurring invoices |
| invoice_items | tenant, invoice_id, description_key, amount, type |
| invoice_adjustments | tenant, invoice_id, signed amount, reason, approved_by |
| financial_accounts | tenant, name, type BANK/CASH/CLEARING, masked details, opening date/balance |
| payment_orders | tenant, flat_id, provider, merchant account ref, amount, status, external_order_id, idempotency_key |
| payments | tenant, flat_id, order_id optional, amount, currency, method, status, external_payment_id, reference, confirmed_at |
| payment_allocations | tenant, payment_id, invoice_id, amount; positive, total <= captured net amount |
| receipts | tenant, payment_id, receipt_no unique tenant, issued_at, status, storage_key |
| payment_reversals | tenant, payment_id, type, amount, external_ref, reason, status |
| gateway_accounts | tenant, provider, external merchant ref, onboarding status, secret reference only |
| webhook_events | provider, external_event_id unique per provider, tenant resolved via trusted mapping, payload_hash, processing status, attempts |
| settlements | tenant, external_settlement_id, gross, fees, refunds, net, date, account_id, status |
| settlement_items | tenant, settlement_id, payment_id/reversal_id, amount, kind |
| vendors | tenant, name, contact optional, active |
| expense_categories | tenant, code, label_en, label_te, active |
| expenses | tenant, category_id, vendor_id, incurred_date, amount, status, notes, approved_by |
| expense_payments | tenant, expense_id, account_id, amount, date, reference |
| tanker_deliveries | tenant, expense_id, vendor_id, litres > 0, delivery_date, vehicle_ref optional |
| attachments | tenant, owner_type/id validated, private object key, mime, size, checksum, visibility, scan_status |
| cashbook_entries | tenant, account_id, source_type/id, event_kind, signed amount, effective_date, reversal_of; unique source/event/account where applicable |
| bank_imports | tenant, account_id, file_hash, status |
| bank_statement_lines | tenant, import_id, date, signed amount, bank_ref, fingerprint, matching_status |
| reconciliation_matches | tenant, bank_line_id, cashbook_entry_id, matched_amount, approved_by |
| monthly_statements | tenant, period, version, status, snapshot_json, published_at, locked_by; unique tenant/period/version |
| notices | tenant, title/body en/te, status, publish_at |
| notification_jobs | tenant, recipient, template_key, locale, dedupe_key, status, attempts |
| audit_events | tenant nullable for platform, actor, action, entity_type/id, redacted changes, timestamp, correlation_id |
| outbox_events | tenant, type, payload, status, retry_at |
| plans/subscriptions | plan code, size limits, fee, tenant subscription dates/status; subscription records tenant scoped |

Add check constraints for amounts/statuses, unique provider IDs scoped to merchant as required, effective date validity and transaction locking for allocation sums. Financial invariants must be enforced transactionally, not only UI. Store append-only cash movements, including clearing-to-bank transfers; no duplicate income on settlement. Gateway fees are actual expenses once recognized. Opening balance is migration baseline, not recurring income. Document cashbook treatment of refunds, credits and liabilities; full accrual/double-entry accounting is future scope. Never derive bank balance solely from invoice totals.

## 6. API contract outline
Tenant routes prefix `/api/v1/apartments/{apartmentId}`; authenticate and check membership for every call. Public gateway webhook uses signature verification rather than resident JWT. All mutations requiring retry safety accept Idempotency-Key with request hash; mismatched reuse returns 409. Return 403 or consistently 404 for unauthorized object access. Use 201 for creation, 202 for async, 409 conflicts, 422 business validation as documented.

| Method | Path relative to prefix | Purpose |
|---|---|---|
| GET/PATCH | /settings | Society configuration |
| GET/POST | /blocks, /flats, /members | Scoped administration |
| PATCH | /flats/{id}, /members/{id} | Update permitted attributes |
| POST | /imports/preview, /imports/{id}/commit | Validate and import |
| GET/POST | /billing-rules | Effective-dated rules |
| POST | /invoices/preview, /invoices/generate | Preview/publish billing |
| GET | /invoices, /invoices/{id}, /dues | Scoped invoice views |
| POST | /invoices/{id}/adjustments | Authorized correction |
| POST | /payment-orders | Server computes outstanding amount |
| GET | /payment-orders/{id}, /payments | Status/history |
| POST | /payments/manual, /payments/{id}/confirm | Offline reconciliation |
| POST | /payments/{id}/reversals | Authorized reversal request |
| GET | /receipts/{id}/pdf | Scoped receipt |
| GET/POST | /vendors, /expense-categories, /expenses | Expense administration |
| PATCH | /expenses/{id} | Draft edits only |
| POST | /expenses/{id}/submit, /approve, /reject, /pay | State transitions (full path under expense ID) |
| GET | /water/deliveries, /water/summary | Water analytics |
| GET/POST | /accounts, /bank-imports | Financial account and statement import |
| POST | /reconciliation/matches | Confirm match |
| GET | /reconciliation/unmatched | Review outstanding |
| POST/GET | /attachments, /attachments/{id} | Authorized upload/download |
| GET | /dashboard, /statements, /statements/{id} | Role-specific summaries |
| POST | /statements/preview, /statements/{id}/publish, /statements/{id}/reopen | Month-end workflow |
| GET | /statements/{id}/pdf, /exports/dues, /exports/expenses | Reports |
| GET/POST | /notices | Read/publish permitted notices |
| POST | /reminders | Queue scoped reminder |
| GET | /audit-events | Admin audit |

Global routes: POST /api/v1/auth/login, /refresh, /logout, /invite/accept, /password-reset/request, /password-reset/confirm; GET /api/v1/me, PATCH /api/v1/me/preferences; platform admin GET/POST /api/v1/platform/apartments; POST /api/v1/webhooks/payments/{provider}. OTP adapter optional for pilot, mandatory before enabling OTP UI. Use no hardcoded production OTP.

Example create order request: `{ "invoiceIds": ["uuid"], "amount": "2500.00" }`; server verifies allocation, tenant, currency and balance; response `{ "orderId": "uuid", "status": "CREATED", "amount": "2500.00", "currency": "INR", "checkout": {} }` (checkout fields provider-specific). Expense request `{ "categoryId": "uuid", "vendorId": "uuid", "incurredDate": "2026-10-01", "amount": "2800.00", "tanker": { "litres": 12000 } }`. Document full schemas and role matrices in generated OpenAPI; examples are not exhaustive.

## 7. Payment integration — production-critical
Implement PaymentProvider interface for createOrder, verifyWebhook, fetchPayment, fetchSettlement and refund where supported. Mock provider for automated tests, then one approved provider (evaluate Razorpay/Cashfree or alternatives and marketplace/submerchant eligibility). Society-specific KYC, authorized bank account ownership, merchant mapping and direct settlement must be verified before enabling live collections. Do not collect money into developer's account or use pooled funds. Do not assume a normal single-merchant checkout can route to multiple societies. Hosted checkout; do not store PAN/CVV/UPI PIN. Validate raw-body signature, timestamp/replay per provider docs, external IDs, expected amount/currency and merchant; durable event record then idempotent processing. Handle out-of-order, duplicate and delayed callbacks, failures, refunds, chargebacks, concurrent payments and overpayments as credit or review. Browser success shows pending verification until server confirms. Receipt and cashbook/allocation updates atomic, notifications via outbox. Scheduled reconciliation checks pending events and settlement discrepancies. Separate sandbox/live keys, issuer and audience; no cross-environment JWT acceptance. QR optional: signed/opaque short-lived link to authenticated dues page, no public balance or identity disclosure. Never promise zero gateway fees.

## 8. Security, privacy and operations
Spring Security deny by default; short-lived access JWT with validated algorithm/issuer/audience/expiry, rotated refresh tokens hashed at rest, revoke on logout or membership removal; secure HttpOnly SameSite cookies where appropriate, CSRF protection for cookie-backed operations, narrow CORS. Avoid localStorage for long-lived tokens. Passwords Argon2id or BCrypt, rate-limit auth/OTP/payment endpoints, generic auth errors, admin MFA before production. Enforce tenant and flat ownership for every read/write, including files, exports, jobs and webhook mapping. Audit all financial changes and role changes; redact tokens, PII and bank details from logs. Attachments private, size/type whitelist and content inspection, malware scanning, short-lived authorized signed URLs; no executable uploads. Encrypt transit and storage; backups encrypted, test restore. Adopt least privilege DB users and secret rotation. India-region hosting preferred, document subprocessors and privacy notices, retention, access/correction/deletion requests and incident response. Obtain legal/accounting review of DPDP obligations, society rules, GST invoices, tax and payment contracts before production; this spec is not legal advice or compliance certification. Do not delete financial records subject to retention obligations. No resident PII in seed data. Monitoring: request latency, error rates, DB pool, job lag, webhook/settlement failures, backup success. Target pilot RPO 24h/RTO 4h subject to verification; improve at scale. Subscription suspension preserves read/export access under agreed policy.

## 9. Localization
Use en-IN and te-IN keys, no embedded UI strings in components. Backend returns stable message codes; translate receipts, statements, notices and errors. Use UTF-8 throughout, INR Indian grouping, dates in preferred locale, Asia/Kolkata. Telugu examples: Maintenance — నిర్వహణ రుసుము; Pay now — ఇప్పుడే చెల్లించండి; Pending dues — బాకీ మొత్తం; Expenses — ఖర్చులు; Water tanker — నీటి ట్యాంకర్; Receipt — రసీదు. Preserve entered names and vendor text. Admin can author both notice versions; clearly mark fallback to English. Ensure PDF Telugu shaping and licensed embedded fonts actually render correctly; visual test, do not assume default PDF fonts work. Native Telugu reviewer must validate terminology. Language toggle visible at login and settings. No external translation service without privacy review.

## 10. Test and acceptance plan
Unit tests: amounts, rounding, due days (including February), invoice states, allocations, expense workflow and statement calculations. Integration tests with real PostgreSQL/Testcontainers: Flyway clean install, tenant FK constraints, concurrent invoice generation, duplicate webhooks, concurrent payments, credit allocation, reversals, settlement fees, statement locking, import rollback and permission checks. E2E: admin imports 50 flats, issues 50 invoices, resident pays via mock, reload verifies receipt, treasurer records tanker, admin publishes statement, resident sees approved totals in both languages. Negative tests: tenant A cannot access B by guessed IDs, resident cannot see neighbor records, tampered signature/amount/merchant rejected, invalid OTP/rate limit, expired token, unsafe upload, CSV injection, duplicate reference, browser redirect cannot mark paid. Test offline/slow network recovery without duplicate mutations. No cached private data shared between users. Accessibility and mobile 360px viewport checks. Load test representative 100,000-flat seed, monthly batch and 200 concurrent active users initially; provisional p95 <500ms for typical reads excluding external calls, measure rather than assert. Security dependency scans, lint, build, unit and integration gates in CI. Verify backup restore, financial totals against manually calculated fixtures. Never claim bug-free; document defects and severity.

## 11. Implementation milestones and estimates
Estimates are planning assumptions for an experienced solo Java/React developer using AI assistance; actual time depends on reviews, payment approval and quality. Prototype 30–50h (mock payments, limited flows); production-oriented pilot ~160–240h total, including hardening; native React Native later ~60–120h additional. At 10h/week pilot ~16–24 weeks, external approval may add elapsed time. Earlier 100–160h estimate was for narrower MVP, not all controls here.

| Milestone | Output / exit gate |
|---|---|
| M0 | Repo, ADRs, pinned versions, local compose, CI, README; one-command startup verified |
| M1 | Identity, tenant isolation, roles, onboarding/import; cross-tenant tests pass |
| M2 | Billing, invoices, dues, manual payments, cashbook; 50-flat fixture reconciles |
| M3 | Mock provider/receipt, idempotency, refunds, reconciliation; failure tests pass |
| M4 | Expenses, approvals, tankers, statements, export; sample balances verified |
| M5 | Ten screens, supporting pages, English/Telugu, PWA, E2E and accessibility |
| M6 | Approved sandbox provider integration, security review, backup/restore, staging deployment |
| M7 | Association consent, KYC/live configuration, controlled pilot 5–10 residents then 50, run parallel with old books for 1–2 billing cycles |
| M8 | Paid validation with 10 apartments, cost/retention metrics, scale based on measured usage |

Do not build native app until pilot feedback. Use PWA install instructions for Android/iOS, static shell caching only. Pilot targets: zero unexplained financial discrepancies, zero cross-tenant findings, majority of payments recorded without screenshots, measure treasurer time saved, resident task completion and willingness to pay. Stop rollout on serious money/security issues.

## 12. Deliverables and definition of done
Source repository, migrations, seeded demo (fictional 2 societies for isolation including 50 flats), runnable Docker Compose, `.env.example`, README exact commands, OpenAPI, architecture/ER diagram, unit/integration/E2E tests, CI, deployment and backup runbook, provider setup guide, privacy/security checklist, implementation status and known limitations. No secrets or real resident data. Demo login only in dev/test. Each feature is done only if UI/API/database validation, role enforcement, telemetry and tests are present. Provide actual command results and outstanding blockers. Do not silently skip failures or substitute placeholder implementation in production paths.

## 13. Decisions requiring owner confirmation before live launch
Product/legal name; association registration and bank account eligibility; selected payment provider and settlement/fee terms; billing responsibility, partial and advance rules, late fee policy; expense approval configuration and resident evidence privacy; tax treatment and accountant-reviewed reports; hosting budget/domain; retention/consent; Telugu translations; pilot consent. Defaults in this file are provisional and should not block local mock development.

## 14. First prompt to execute
Read this specification completely. Inspect the repository. Create a milestone plan and architecture decisions, then implement M0 and M1 with runnable code and tests. Run the build and test commands, report actual results and blockers, and update IMPLEMENTATION_STATUS.md. Continue milestone by milestone only after the previous milestone passes. Use mock payment and notification adapters until production provider decisions are approved. Do not deploy or use real money. Prefer maintainable, secure code over completing all modules in one unverified generation.
