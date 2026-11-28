# ADR-0011: Razorpay sandbox adapter

Status: Accepted — 2026-11-28 (M6). The owner chose Razorpay for the sandbox integration. Live mode remains
owner-gated (spec §11 M7).

## Context
Spec §7: one approved provider, society-specific KYC, direct settlement to the society's own account, no pooled
or developer accounts, hosted checkout, verified webhooks, server-side confirmation, settlement reconciliation.
Spec §0: never invent gateway contracts.

## Decision
* **Sources.** Implemented only from Razorpay's public docs (read 2026-11-28): Orders (`POST /v1/orders`),
  Payments (`GET /v1/payments/{id}`, `GET /v1/orders/{id}/payments`), Refunds (`POST /v1/payments/{id}/refund`
  with `X-Refund-Idempotency`), Settlements (`GET /v1/settlements/{id}`, `GET /v1/settlements/recon/combined`),
  Standard Checkout (`checkout.js`, handler fields, `order_id|payment_id` HMAC), webhook validation
  (`X-Razorpay-Signature` = hex HMAC-SHA256 of the raw body with the webhook secret; `x-razorpay-event-id` unique
  per event; duplicates and out-of-order delivery expected) and payload layouts for payment, refund and dispute events.
* **Not documented → not relied on.** The `settlement.processed` payload page returned 404 and the `order.paid`
  layout was not available: `order.paid` is stored and ignored (captures arrive as `payment.captured`); a settlement
  id is used from the event only if present, and staff can import a settlement by id. Razorpay documents no CSP
  domains; only `checkout.razorpay.com` is documented. `payment_capture` on orders is not documented on the pages
  read, so automatic capture is configured in the Dashboard.
* **One Razorpay account per society.** Credentials (key id, key secret, webhook secret) are configuration keyed by
  the account id (`acc_...`) and loaded from a mounted secret file; the database stores only the account id and a
  `secret_ref`. The webhook's `account_id` selects which secret verifies it; nothing in the body is trusted before
  the signature check. Only `rzp_test_` keys are accepted unless `live-approved` is set.
* **Activation.** A Razorpay link starts PENDING_VERIFICATION; only the platform super admin activates it after
  confirming KYC and direct settlement (audited `GATEWAY_ACCOUNT_VERIFIED`).
* **Replay.** Razorpay signs no timestamp; events are deduplicated by event id, and the signed `created_at` must be
  within 7 days.
* **Checkout return.** The browser posts `razorpay_payment_id` + `razorpay_signature`; the server verifies the
  signature with the key secret and then fetches the order's payments from Razorpay. Money is recorded only through
  the normal event pipeline from provider data.
* **Settlement assembly.** Totals from `GET /settlements/{id}`; items from the recon report of the settlement's IST
  day filtered by `settlement_id`; fee per capture = `amount − credit`; refunds = `debit`; transfers/adjustments
  surface as discrepancies for review. The existing settlement rules (net = gross − fees − refunds, every line known
  and unsettled) apply unchanged.

## Consequences
* No live account was contacted; tests use documented shapes (unit tests with a mock HTTP server and an integration
  test with a stub server through the full pipeline). The first sandbox run must confirm webhook delivery, auto
  capture, recon timing and CSP hosts (`docs/deployment.md` §2).
* Adding another society means adding its account to the secret file and restarting the backend.
