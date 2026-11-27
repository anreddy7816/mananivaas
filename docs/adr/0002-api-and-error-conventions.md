# ADR-0002: REST conventions and error model

Status: Accepted — 2026-11-27

## Decision
* REST JSON under `/api/v1`; tenant routes under `/api/v1/apartments/{apartmentId}`.
* Errors are RFC 9457 `application/problem+json` with extra members:
  `code` (stable, e.g. `TENANT_NOT_FOUND`), `errors[]` (`field`, `code`, `message`) and
  `correlationId`. No stack traces or exception class names.
* Every request gets a correlation ID (`X-Correlation-Id`, accepted if it matches
  `[A-Za-z0-9-]{8,64}`, otherwise generated), echoed in the response and logged via MDC.
* Status codes: 201 create, 202 async, 400 malformed, 401 unauthenticated, 403 permission denied
  within own tenant, 404 unknown *or foreign-tenant* object, 409 conflict/duplicate/stale version,
  422 business-rule violation, 429 rate limited.
* Pagination: `page` (0-based), `size` default 20, max 100; `sort` limited to a per-endpoint
  whitelist; response `{items, page, size, totalElements, totalPages}`.
* Mutable records use `@Version`; clients send `version` on PATCH, mismatch → 409.
* Idempotency-Key with request hash is required for retry-sensitive mutations from M2 (invoice
  generation, payments); mismatched reuse → 409.
