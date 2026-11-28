# ADR-0014: Shared rate limiting and trusted client IPs

Status: Accepted — 2026-11-28. Closes security review item C (`docs/security-review-m6.md`); supersedes the
single-instance limiter noted in ADR-0004.

## Context
The limiter for sign-in, refresh, password reset, invitations and MFA was an in-memory map: each backend instance
counted separately, and a restart reset it. While reviewing it we also found that client IPs could be spoofed:
`forward-headers-strategy: framework` trusted the left-most `X-Forwarded-For` value from any caller, and nginx appends
to (rather than replaces) that header, so rotating a fake value per request escaped every per-IP limit.

## Decision
* **Store:** PostgreSQL table `rate_limit_buckets` (key hash, minute, hits), so no new infrastructure (no Redis).
  One statement per check: `INSERT … ON CONFLICT DO UPDATE … RETURNING` plus the previous minute's count.
* **Algorithm:** sliding-window estimate `current + previous × unelapsed share of the minute`, which avoids the double
  burst of a plain fixed window at minute boundaries. Limits unchanged (`AUTH_RATE_LIMIT_PER_MINUTE`, default 10).
* **Privacy:** keys are SHA-256 hashed (they contain emails and mobile numbers).
* **Isolation from business transactions:** the limiter has its own 4-connection Hikari pool with auto-commit. A
  failed login still counts (its transaction rolls back, the counter does not), and a login flood cannot cause pool
  starvation (no thread waits for a second connection from the pool it already holds one of).
* **Webhooks:** per-IP cap before signature checks (`app.security.webhook-rate-limit-per-minute`, default 600);
  providers retry non-2xx deliveries, so nothing is lost. Proxy-level limits remain advisable (`docs/deployment.md`).
* **Client IP:** `forward-headers-strategy: native` (Tomcat `RemoteIpValve`): `X-Forwarded-For` is read right to
  left, trusting only loopback/private-network proxies (override with `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES`).
  Client-supplied values in front of the proxy-appended address are ignored.
* **Housekeeping:** counters older than three minutes are purged every 5 minutes.

## Consequences
* One extra small DB round trip per rate-limited request (auth endpoints and webhooks only).
* If the TLS proxy runs on a public address, it must be added to the trusted proxies, or every request would appear
  to come from the proxy.
* `ClientIpIT` (real HTTP through Tomcat) and `RateLimiterIT` (two limiter instances on one database) guard both
  properties.
