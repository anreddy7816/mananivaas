# Security and privacy checklist

Legend: ✅ implemented and tested · 🟡 partial · ⬜ not started. This is not a compliance certification
or legal advice; DPDP, GST, society-rule and payment-contract review by qualified professionals is required
before production.

## Identity and sessions
- ✅ BCrypt(12) password hashing; 10–128 character policy
- ✅ Generic login error; timing equalized for unknown users
- ✅ Access JWT 15 min, HS256 only, issuer/audience/expiry validated; per-environment issuer/audience/secret (`AuthIT`)
- ✅ Refresh tokens: random 256-bit, SHA-256 at rest, rotated, reuse revokes family, HttpOnly+Secure+SameSite=Strict cookie scoped to `/api/v1/auth`
- ✅ CSRF: cookie endpoints require `X-Requested-With`; all others bearer-only; narrow CORS allow-list
- ✅ Logout and password reset revoke refresh tokens; revoked membership loses access immediately
- ✅ Access token kept in memory only (E2E checks web storage holds no JWT)
- 🟡 Rate limiting (in-memory, single instance) — move to shared store before scaling out
- ⬜ Admin MFA (required before production)
- ⬜ OTP login (adapter only after provider approval; never hardcoded OTP)

## Tenant isolation and authorization
- ✅ Composite tenant FKs (DB rejects cross-tenant references) — `SchemaIT`
- ✅ No unscoped repository finders for tenant data — `SchemaIT`
- ✅ Membership check on every tenant route; 404 for foreign tenants; role matrix — `TenantIsolationIT`
- ✅ Residents see only their own flats; no member/contact data exposed to residents
- ✅ Super admin has no implicit tenant access; no impersonation
- ⬜ Emergency support access with explicit authorization, expiry and audit (not built)
- ⬜ PostgreSQL RLS defense-in-depth (deferred, ADR-0003)

## Data handling
- ✅ Audit log for role/membership/flat/import/settings/platform changes, same transaction; secrets redacted
- ✅ Tokens never logged; mock mail gateway logs template name only; invite/reset tokens in URL fragment
- ✅ Admin-entered identifiers never attached to existing accounts (takeover guard) — `MembersIT`
- ✅ Upload limits: 2 MB, CSV/XLSX only, extension and magic-byte check, UTF-8 enforced, formulas never evaluated, 5,000 rows
- ✅ CSV formula-injection escaping on exported error files — `CsvSafeTest`, `ImportIT`
- ✅ Problem details without stack traces; correlation IDs
- ⬜ Malware scanning / attachment storage (M4 attachments)
- ⬜ Encryption at rest, backups, restore drill (M6; target RPO 24h / RTO 4h)
- ⬜ Retention/deletion process, privacy notice, subprocessor list, incident response plan
- ⬜ Least-privilege DB users (app user without DDL; migrations user separate)

## Payments (M3+, owner-gated)
- ⬜ Mock provider only; signature/replay/amount/merchant verification; no browser-redirect "paid"
- ⬜ Society-specific KYC and direct settlement verified before any live collection

## Supply chain / CI
- ✅ Exact pinned frontend versions + lockfile; Spring Boot BOM-managed backend versions
- 🟡 CI: `npm audit` (high), dependency-review on PRs; add OWASP dependency-check / Trivy for Java and images
- ✅ Containers run as non-root (backend)
