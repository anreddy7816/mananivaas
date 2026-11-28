# ADR-0012: Admin MFA (TOTP)

Status: Accepted — 2026-11-28. Closes security review item A (`docs/security-review-m6.md`); spec §8 "admin MFA before
production".

## Decision
* **Factor:** TOTP (RFC 6238: HMAC-SHA1, 30 s, 6 digits) with any standard authenticator app. Implemented in-house
  (`Totp`, ~100 lines, checked against the RFC test vectors) instead of adding a dependency. SMS OTP was rejected: it
  costs money per message, needs a provider contract, and is weaker against SIM swap.
* **Who:** enforced for SUPER_ADMIN and active APARTMENT_ADMIN/TREASURER memberships (`MfaPolicy`). Residents may turn
  it on voluntarily. `app.mfa.enforced` defaults to **true**; only the dev profile and the general test suite turn it
  off (`MfaIT` and the opt-in E2E spec run with it on).
* **Enforcement points:** `TenantAccessInterceptor` (any tenant route for a caller holding an admin/treasurer role in
  that society) and `PlatformAdminGuard` (every platform route). Failure: 403 `MFA_REQUIRED`. `/me` exposes
  `mfa.required/satisfied`, so the UI sends the user to the set-up screen first.
* **Session strength:** access tokens carry `mfa: true` only when issued after a second factor; the flag is stored on
  the refresh-token row and carried through rotation. Enabling MFA and a platform reset revoke all of the user's
  sessions.
* **Login:** after a correct password a user with MFA on gets only a single-use challenge token (hashed in
  `mfa_challenges`, 5-minute TTL, burnt after 5 wrong codes, IP rate limit). No tokens or cookie are set until
  `/auth/mfa/verify` succeeds.
* **Codes:** ±1 step drift; each accepted step is recorded (`mfa_last_step`) so a code cannot be replayed. 10
  one-time recovery codes (50 bits each, SHA-256 hashed), shown once; regenerating needs a current code.
* **Secret storage:** AES-256-GCM with `app.mfa.encryption-key` (secret file / env, never the DB or git). Losing the
  key means every user must re-enrol; rotating it needs a re-encryption job (not built).
* **Enrolment:** password re-check, then confirm with a code before MFA turns on. No QR code: the screen shows the
  grouped setup key and an `otpauth://` link (opens the app on phones). A QR renderer can be added later without
  API changes.
* **Recovery:** recovery codes; otherwise the platform operator resets MFA after verifying identity out of band
  (audited `MFA_RESET_BY_PLATFORM`; cannot reset themselves). A lost super-admin device with no codes needs a
  database operation by the owner.
* **Audit:** `MFA_ENABLED`, `MFA_DISABLED`, `MFA_RECOVERY_CODE_USED`, `MFA_RECOVERY_CODES_REGENERATED`,
  `MFA_RESET_BY_PLATFORM`. Codes, secrets and challenge tokens are never logged or audited.

## Consequences
* Every production/staging environment must set `MFA_ENCRYPTION_KEY` (startup fails without it).
* Existing admins are sent to the set-up screen at their next sign-in once deployed with enforcement on.
* Admins can no longer switch MFA off while they hold the role (`MFA_REQUIRED_FOR_ROLE`).
