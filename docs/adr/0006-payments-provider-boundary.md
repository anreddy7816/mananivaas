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
