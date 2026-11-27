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

**SUPER_ADMIN** (platform attribute, not a membership): onboard societies, suspend/reactivate, list operational
metadata (name, code, status, flat count). **No** access to any tenant route unless separately invited as a member.

Response rules: no membership in the society → `404 TENANT_NOT_FOUND`; member without permission → `403 PERMISSION_DENIED`;
resident requesting a neighbour's flat → `404 FLAT_NOT_FOUND`. Suspended society → reads allowed, writes `403 TENANT_SUSPENDED`.

M2 rules: with the society setting `paymentMakerChecker` on, the person who recorded a payment cannot confirm it
(`422 SELF_CONFIRMATION_NOT_ALLOWED`). A resident requesting a neighbour's invoice or payment gets `404 INVOICE_NOT_FOUND` /
`404 PAYMENT_NOT_FOUND`.

Later milestones add: online payments and receipts (M3), expenses with maker-checker, statements and exports (M4).
