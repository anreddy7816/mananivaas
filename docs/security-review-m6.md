# Security review — M6 (2026-11-28)

Scope: backend (Spring Boot 3.5, PostgreSQL), frontend (React/Vite, nginx), payment provider boundary
(mock + Razorpay sandbox), backups. Method: automated sweeps and tests run in CI/locally, targeted code review,
dependency audit. This is an engineering review, **not** an independent penetration test or compliance
certification (spec §8); an external review is still required before live payments.

## Automated checks (all executed, passing)

| Check | Result |
|---|---|
| `SecuritySweepIT`: every registered tenant endpoint called by another society's admin | all ~80 tenant routes → 404 `TENANT_NOT_FOUND` |
| `SecuritySweepIT`: every endpoint without a token | all non-public routes → 401 (public: auth flows, provider webhooks, health) |
| `SecuritySweepIT`: actuator and platform routes for ordinary users | actuator except health denied; platform routes 403 for society admins |
| Existing suites: tenant isolation, roles, resident scoping, token tampering, rate limits, upload safety, webhook signature/replay/tamper, CSV injection | pass (`./mvnw verify`) |
| `npm audit` (prod and dev) | 0 vulnerabilities |
| Secret scan of tracked files (live keys, private keys, hard-coded passwords) | none found |
| SQL built by string concatenation with input | none (only a fixed constant) |
| Logging of tokens/passwords/PII | none found |
| axe accessibility (M5) | 0 violations |

## Fixed in this review

| # | Finding | Severity | Fix |
|---|---|---|---|
| 1 | `/actuator/info` (and any future actuator endpoint) reachable by any signed-in user | Low | `SecurityConfig`: actuator denied except health |
| 2 | `GET /receipts` without `number` → HTTP 500 (unsatisfied parameter condition fell through to the generic handler) | Low | mapped to 400 `MALFORMED_REQUEST` |
| 3 | nginx dropped security headers in locations with their own `add_header` (found in M5) | Medium | shared `security-headers.conf` included per location |
| 4 | Client IP spoofable via `X-Forwarded-For` (left-most value trusted from any caller), defeating per-IP rate limits (found 2026-11-28) | Medium | trusted-proxy parsing (Tomcat RemoteIpValve), `ClientIpIT` (ADR-0014) |

## Verified controls

- JWT: HS256 only; issuer, audience, expiry validated; per-environment issuer/audience. Refresh token: HttpOnly,
  Secure, SameSite=Strict, rotated, reuse detection; cookie endpoints require the `X-Requested-With` header.
- Tenant isolation: repository rule (no unscoped finders, `SchemaIT`), composite foreign keys, per-request roles,
  404 for foreign objects, resident row-level scope.
- Money: BigDecimal end to end; amounts as strings in JSON; paise only at the provider boundary.
- Payments: webhook signature on raw bytes, durable dedupe, mismatch → review without money effect, server-side
  fetch before recording, browser never marks paid, provider calls outside DB transactions, live keys refused
  without explicit approval, per-society credentials outside the database.
- Uploads: magic-byte type check, 2 MB cap, checksum, private by default, `nosniff`, `no-store`.
- Exports: formula-injection escaping; exports audited.
- PWA: service worker never caches `/api`.
- Backups: encrypted, checksummed, restore drill executed (see `docs/deployment.md`).

## Open items (must be closed or accepted by the owner before production)

| # | Item | Severity | Note |
|---|---|---|---|
| A | ~~Admin MFA is not implemented~~ — **closed 2026-11-28** (ADR-0012: TOTP enforced for admins, treasurers, super admins) | ~~High~~ | `MfaIT`, opt-in E2E; set `MFA_ENCRYPTION_KEY` per environment |
| B | ~~No malware scanning of uploads~~ — **closed 2026-11-28** (ADR-0013: ClamAV, fail closed, infected files deleted) | ~~Medium~~ | `AttachmentScanIT`; confirm with the EICAR file on staging |
| C | ~~Rate limiter is in-process; webhooks unlimited~~ — **closed 2026-11-28** (ADR-0014: PostgreSQL-backed shared limiter, webhook per-IP cap) | ~~Medium~~ | `RateLimiterIT`, `ClientIpIT`; proxy-level limits still advisable |
| D | Razorpay Checkout CSP frame hosts are not documented by Razorpay | Low | confirm in sandbox via CSP violation reports (`docs/deployment.md` §2.8) |
| E | ~~Application connects with the schema-owner role~~ — **closed 2026-11-28** (ADR-0015: owner for Flyway only, restricted runtime role, insert-only audit/cashbook) | ~~Low~~ | `DatabaseRolesIT`; all ITs run as the runtime role |
| F | Idempotency keys for manual payments are scoped per society + action, not per user | Low | keys are random 122-bit UUIDs from staff clients; scope per user if staff count grows |
| G | No OWASP dependency-check run for Maven (CI has GitHub dependency review) | Low | enable dependency-check or Dependabot alerts in the repository |
| H | Docker images, compose and CI workflow untested locally (no Docker on the authoring machine) | Medium | run CI and a staging deploy |
| I | Independent security review / penetration test | — | required by spec §11 M6 exit before live money |
