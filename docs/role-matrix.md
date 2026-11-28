# Role matrix (M1–M2)

Source of truth: `backend/src/main/java/com/mananivaas/membership/Permission.java` (pinned by `PermissionTest`).
Roles are per society membership; a user may hold several roles in one society and roles in several societies.

| Permission | APARTMENT_ADMIN | TREASURER | RESIDENT |
|---|:-:|:-:|:-:|
| SETTINGS_READ (GET /settings) | ✓ | ✓ | ✓ |
| SETTINGS_WRITE (PATCH /settings) | ✓ | | |
| FLATS_READ_ALL (all flats, occupants) | ✓ | ✓ | |
| FLATS_READ_OWN (own assigned flats only) | ✓ | ✓ | ✓ |
| FLATS_WRITE (blocks, flats) | ✓ | | |
| MEMBERS_READ | ✓ | ✓ | |
| MEMBERS_WRITE (invite, revoke, assign flats) | ✓ | | |
| IMPORT (flats/members onboarding) | ✓ | | |
| AUDIT_READ | ✓ | | |
| **M2 — billing, payments, cashbook** | | | |
| BILLING_READ (all invoices/payments/dues, dashboard, billing rules) | ✓ | ✓ | |
| BILLING_READ_OWN (own flats' invoices, payments, dues) | ✓ | ✓ | ✓ |
| BILLING_RULES_WRITE (new effective-dated rule) | ✓ | | |
| INVOICE_GENERATE (preview, generate, convert opening arrears) | ✓ | ✓ | |
| INVOICE_ADJUST (credit/debit adjustment on an issued invoice) | ✓ | | |
| PAYMENT_RECORD (manual payment, allocation preview) | ✓ | ✓ | |
| PAYMENT_CONFIRM (confirm, reject, apply advance credit) | ✓ | ✓ | |
| PAYMENT_REVERSE (reverse a confirmed payment) | ✓ | | |
| ACCOUNTS_READ (accounts, balances, cashbook entries) | ✓ | ✓ | |
| ACCOUNTS_WRITE (create account with opening balance) | ✓ | | |
| ACCOUNT_TRANSFER (move money between society accounts) | ✓ | ✓ | |
| **M3 — online payments, receipts, refunds, reconciliation** | | | |
| PAYMENT_ORDER_CREATE (quote, start online payment, mock checkout) — residents for own flats only | ✓ | ✓ | ✓ |
| BILLING_READ_OWN also covers: own payment orders, receipts and receipt PDFs | ✓ | ✓ | ✓ |
| BILLING_READ also covers: receipt lookup by number (verification), refund history | ✓ | ✓ | |
| PAYMENT_REFUND (provider refund of an online payment) | ✓ | | |
| GATEWAY_CONFIGURE (link/suspend payment gateway; mock only until a provider is approved) | ✓ | | |
| RECONCILE (bank statement import, matching, settlements, provider events, mock settlement) | ✓ | ✓ | |
| **M4 — expenses, water, statements, exports** | | | |
| EXPENSE_READ (expense register, vendors) | ✓ | ✓ | |
| EXPENSE_WRITE (create/edit drafts, submit, attach evidence, add vendors) | ✓ | ✓ | |
| EXPENSE_APPROVE (approve/reject; share evidence with residents) | ✓ | | |
| EXPENSE_PAY (record expense payments) | ✓ | ✓ | |
| EXPENSE_CORRECT (reverse an expense payment, void an unpaid expense) | ✓ | | |
| EXPENSE_CATEGORY_WRITE (bilingual categories) | ✓ | | |
| WATER_READ (tanker analytics; residents see approved deliveries only) | ✓ | ✓ | ✓ |
| STATEMENT_READ (residents: published statements, category totals, shared evidence only) | ✓ | ✓ | ✓ |
| STATEMENT_PREPARE (preview, lock a completed month as a new version) | ✓ | ✓ | |
| STATEMENT_PUBLISH (publish to residents, reopen with a reason) | ✓ | | |
| EXPORT (society-wide dues and expenses CSV/PDF; audited) | ✓ | ✓ | |
| **M5 — notices and reminders** | | | |
| NOTICE_READ (residents: published notices only) | ✓ | ✓ | ✓ |
| NOTICE_MANAGE (draft, publish, archive, email members) | ✓ | ✓ | |
| REMINDER_SEND (dues reminder to a flat's billing-responsible member) | ✓ | ✓ | |
| NOTIFICATION_LOG_READ (delivery log) | ✓ | ✓ | |

**SUPER_ADMIN** (platform attribute, not a membership): onboard societies, suspend/reactivate, list operational
metadata (name, code, status, flat count), list payment provider links and activate a real provider link after confirming
KYC and direct settlement (M6), reset a user's two-step verification after out-of-band identity checks.

**Two-step verification (ADR-0012):** SUPER_ADMIN, APARTMENT_ADMIN and TREASURER must sign in with an authenticator
code before any privileged route (403 `MFA_REQUIRED` otherwise); RESIDENT may opt in. Every user manages their own MFA
under `/api/v1/me/mfa`. **No** access to any tenant route unless separately invited as a member.

Response rules: no membership in the society → `404 TENANT_NOT_FOUND`; member without permission → `403 PERMISSION_DENIED`;
resident requesting a neighbour's flat → `404 FLAT_NOT_FOUND`. Suspended society → reads allowed, writes `403 TENANT_SUSPENDED`.

M2 rules: with the society setting `paymentMakerChecker` on, the person who recorded a payment cannot confirm it
(`422 SELF_CONFIRMATION_NOT_ALLOWED`). A resident requesting a neighbour's invoice or payment gets `404 INVOICE_NOT_FOUND` /
`404 PAYMENT_NOT_FOUND`.

M3 rules: provider webhooks (`POST /api/v1/webhooks/payments/{provider}`) carry no user token; they are authenticated by the
provider signature over the raw body and mapped to a society only through `gateway_accounts`. A resident requesting a
neighbour's order or receipt gets `404 PAYMENT_ORDER_NOT_FOUND` / `404 RECEIPT_NOT_FOUND`. Online payments cannot be
manually reversed (`422 ONLINE_PAYMENT_USE_REFUND`).

M4 rules: with `expenseMakerChecker` on (default), the person who created or submitted an expense cannot approve or reject it
(`422 SELF_APPROVAL_NOT_ALLOWED`). While a month's statement is locked or published, cash movements dated in it are refused
(`422 PERIOD_LOCKED`); provider events dated in it are booked on today's date. Residents get `404 STATEMENT_NOT_FOUND` for
unpublished statements and `404 ATTACHMENT_NOT_FOUND` for private evidence.
