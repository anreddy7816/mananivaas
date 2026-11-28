# ADR-0006: Payment provider boundary

Status: Accepted (implementation in M3) — 2026-11-27

## Decision
* A `PaymentProvider` port: `createOrder`, `verifyWebhook`, `fetchPayment`, `fetchSettlement`,
  `refund` (where supported). Only a **mock** adapter is implemented until the owner approves a
  provider and society-level KYC/direct settlement is verified (spec §7).
* No provider API contract is invented. Real adapters are written only from the provider's
  official documentation, with sandbox keys, after merchant/sub-merchant eligibility is confirmed.
* Money never settles to a developer or pooled account. Each society maps to its own verified
  merchant/sub-merchant reference (`gateway_accounts`), with secrets held as references to a secret
  manager, not values.
* A browser redirect never marks anything paid; only a verified webhook or server-side fetch does.
* Amounts are `BigDecimal` internally and converted to integer paise only at the gateway boundary.

## Implementation (M3, 2026-11-28)
* Port `payments/provider/PaymentProvider` (`createOrder`, `verifyWebhook`, `fetchPayment`, `fetchOrder`, `fetchSettlement`,
  `refund`). `fetchOrder` was added to recover missed webhooks. Only `MockPaymentProvider` exists, enabled by
  `app.payments.mock.enabled` (dev/test profiles). Its webhook format and HMAC-SHA256 signature
  (`X-Mock-Timestamp`, `X-Mock-Signature` over `"<ts>.<raw body>"`, 5-minute replay window) are our own and imitate no provider.
* **Orders:** the server validates tenant, flat ownership, invoices and outstanding balance and fixes the amount. The provider is
  called **outside** DB transactions (insert order → `createOrder` deduplicated by our order id → store external id); a retry
  with the same `Idempotency-Key` resumes the unfinished step. Same key + different body → 409.
* **Webhooks:** verify signature → store the normalized event once per `(provider, external_event_id)` (payload minimized to
  fields we use; no payer PII) with the tenant resolved only via `gateway_accounts` → process in its own transaction claimed with
  `FOR UPDATE SKIP LOCKED`. Retryable failures back off exponentially (base 30 s, cap 1 h) and are dead-lettered after 8 attempts;
  mismatches go to `NEEDS_REVIEW` with no money effect. Verification failures return 401 and are never stored.
* **Capture checks before any money effect:** merchant maps to the order's society, order exists, amount and currency equal the
  order, and `fetchPayment` agrees. Capture, allocations, cashbook receipt, receipt and audit commit together. A second capture of
  a paid order becomes advance credit. Late `payment.failed` never undoes a capture; capture after failure wins.
* **Refunds:** admin only; amount reserved while PENDING; effects (credit first, then newest invoice) apply when the provider
  confirms. Chargebacks apply immediately from the verified event.
* **Cashbook:** captures land in a CLEARING account (`RECEIPT`); refunds/chargebacks are outflows there; a settlement records
  `GATEWAY_FEE` (expense) and moves `net` clearing → bank (`SETTLEMENT_OUT/IN`, internal, not income). Settlements are recorded only
  if `net = gross − fees − refunds` and every line maps to a known, unsettled capture/refund; otherwise `DISCREPANCY`, no money moves.
* **Recovery job:** open orders older than 10 minutes are checked with `fetchOrder`; missed captures are processed through the same
  pipeline (`source = RECONCILIATION`). Jobs are safe on several instances.
* **Not yet:** a real adapter must keep raw secrets in a secret manager (`gateway_accounts.secret_ref`), add per-merchant
  signature secrets, and strip PII before storing events. Webhook endpoint rate limiting belongs at the reverse proxy.
