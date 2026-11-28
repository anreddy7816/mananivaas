# ADR-0009: Month-end statements, versions and period locks

Status: Accepted — 2026-11-28 (M4)

## Context
Spec §2 "Month end": opening + actual inflows − actual outflows = closing per account; pending dues and approved unpaid
expenses disclosed separately; internal transfers excluded; preview, reconcile, lock, publish version; reopening requires a
reason, privileged approval and audit; prior versions preserved; residents see only approved items and shared evidence.

## Decision
* **Source of truth:** the append-only cashbook only. Per account: opening (entries before the month, plus any
  `OPENING_BALANCE` baseline), inflows, outflows, closing. Consolidated: collections (`RECEIPT`, `RECEIPT_REVERSAL`, `REFUND`,
  `CHARGEBACK`) − expenses paid (`EXPENSE_PAYMENT`, `EXPENSE_PAYMENT_REVERSAL`) − gateway fees (`GATEWAY_FEE`); internal
  movements (`TRANSFER_*`, `SETTLEMENT_*`) are excluded and must net to zero. The calculator re-checks both identities and
  records a warning if either fails.
* **Cash basis for expense detail:** category totals and expense lines come from expense payments dated in the month, so they add
  up exactly to "expenses paid". Approved-but-unpaid expenses and pending dues are disclosures "as at" preparation time.
* **Versions:** preview writes nothing. Lock (treasurer/admin) stores an immutable JSON snapshot (`statement-v1`) as a new
  version; only completed months can be locked; open items (unreconciled bank lines, settlement discrepancies, events needing
  review, pending confirmations, expenses awaiting approval) must be acknowledged and are printed on the statement. Publish and
  reopen (with reason) are administrator actions, audited. A partial unique index allows one current version per month;
  reopened versions stay readable by staff.
* **Period locks:** while a month is LOCKED or PUBLISHED, user-entered cash movements dated in it are refused (`PERIOD_LOCKED`):
  manual payments (record and confirm), expense payments, transfers, new accounts' opening dates. Provider events (captures,
  settlements) that fall in a locked month are booked on today's date because the money is real.
* **Resident view:** published versions only; evidence files only if an administrator set them to RESIDENTS visibility and the
  expense appears in a published snapshot. No resident or defaulter names are in snapshots.
* **Documents:** PDF via `ReportPdf` (paginated, footer with society, period, version, report version, generation time) using the
  same HarfBuzz-shaped Noto fonts as receipts (ADR-0008); CSV with formula-injection escaping and a UTF-8 BOM.

## Consequences
* Statements cannot drift after locking; corrections are visible as new versions with a reason.
* Not a statutory balance sheet (stated on the document). Accrual accounting and GST are out of scope (spec §2/§5).
* A posting racing with a lock is serialized by locking the society's accounts during lock and expense payments; manual-payment
  confirmation checks the lock in its own transaction (small window documented in IMPLEMENTATION_STATUS).
