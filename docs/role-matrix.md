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

**SUPER_ADMIN** (platform attribute, not a membership): onboard societies, suspend/reactivate, list operational
metadata (name, code, status, flat count). **No** access to any tenant route unless separately invited as a member.

Response rules: no membership in the society → `404 TENANT_NOT_FOUND`; member without permission → `403 PERMISSION_DENIED`;
resident requesting a neighbour's flat → `404 FLAT_NOT_FOUND`. Suspended society → reads allowed, writes `403 TENANT_SUSPENDED`.

M2 rules: with the society setting `paymentMakerChecker` on, the person who recorded a payment cannot confirm it
(`422 SELF_CONFIRMATION_NOT_ALLOWED`). A resident requesting a neighbour's invoice or payment gets `404 INVOICE_NOT_FOUND` /
`404 PAYMENT_NOT_FOUND`.

M3 rules: provider webhooks (`POST /api/v1/webhooks/payments/{provider}`) carry no user token; they are authenticated by the
provider signature over the raw body and mapped to a society only through `gateway_accounts`. A resident requesting a
neighbour's order or receipt gets `404 PAYMENT_ORDER_NOT_FOUND` / `404 RECEIPT_NOT_FOUND`. Online payments cannot be
manually reversed (`422 ONLINE_PAYMENT_USE_REFUND`).

Later milestones add: expenses with maker-checker, statements and exports (M4).
