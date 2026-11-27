# ADR-0004: Authentication and sessions

Status: Accepted — 2026-11-27

## Decision
* Login with normalized email or Indian mobile (`+91XXXXXXXXXX`) + password. Passwords hashed with
  **BCrypt** (cost 12). OTP login is an optional adapter, disabled until a provider is approved; no
  hardcoded OTPs.
* **Access token**: HS256 JWT, 15 min, claims `sub` (user id), `iss`, `aud`, `iat`, `exp`, `jti`.
  Decoded with Spring Security's `NimbusJwtDecoder` restricted to HS256 and validators for issuer,
  audience, expiry. Issuer/audience/secret differ per environment, so tokens are not accepted across
  environments. Returned in the JSON body and kept **in memory** by the SPA (never localStorage).
* **Refresh token**: 256-bit random, stored as SHA-256 hash, 14-day lifetime, delivered in an
  `HttpOnly; Secure; SameSite=Strict; Path=/api/v1/auth` cookie. Rotated on each use; reuse of a
  rotated token revokes the whole token family. Logout and password reset revoke.
* **CSRF**: only `/auth/refresh` and `/auth/logout` read the cookie; they additionally require the
  header `X-Requested-With: myapartment` (cannot be sent cross-origin without a CORS preflight, and
  CORS is restricted to configured origins). All other endpoints are bearer-only, so they are not
  CSRF-exposed.
* Roles are **not** placed in the token; tenant roles are resolved from the DB per request
  (ADR-0003).
* Rate limiting: in-memory fixed window per IP + identifier on login, refresh, password reset and
  invite accept. Must move to a shared store (DB/Redis) before running more than one instance.
* Generic auth error `AUTH_INVALID_CREDENTIALS` regardless of which part was wrong.
* Admin MFA is required before production (not in M1; tracked in status).
