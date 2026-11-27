# ADR-0003: Tenant isolation

Status: Accepted — 2026-11-27

## Context
A cross-tenant leak of resident or financial data is the most serious failure this product can
have (pilot target: zero cross-tenant findings).

## Decision
Layered defenses:

1. **Schema** — every tenant-owned table has `apartment_id NOT NULL` and `UNIQUE (apartment_id, id)`.
   Child tables reference parents with composite FKs `(apartment_id, parent_id)`, so a row can never
   point at another tenant's row even with a bug in service code. Deletes are `RESTRICT`.
2. **Repositories** — tenant entities extend `TenantEntity`; their repositories extend
   `TenantRepository` (a bare `Repository`, not `CrudRepository`) and only expose
   `...ByApartmentIdAnd...` finders. `RepositoryIsolationIT` fails the build if any repository of a
   tenant entity inherits `findById`/`findAll`.
3. **Access check per request** — `TenantAccessInterceptor` rejects any
   `/api/v1/apartments/{id}/**` call from a user without an ACTIVE membership in that apartment
   (404). Services then call `TenantAccess.require(apartmentId, Permission.X)` which loads the
   caller's roles from the DB on every call (so membership removal is effective immediately) and
   returns 403 when the role lacks the permission.
4. **Resident flat scoping** — resident-visible queries join `flat_members` for the caller's
   membership and active date range.
5. **Tests** — cross-tenant integration tests with guessed IDs for every tenant endpoint.

PostgreSQL RLS is **not** enabled now. It may be added as defense-in-depth only with tested
transaction-scoped `SET LOCAL` tenant context and pool safety (spec §5).

## Consequences
Slightly more verbose repositories; one DB lookup of memberships per request (indexed, cheap; can be
cached per request later).
