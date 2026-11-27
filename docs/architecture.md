# Architecture (as built through M1)

```mermaid
flowchart LR
  B[Browser / PWA<br/>React SPA] -- same-origin /api --> P[Reverse proxy / nginx]
  P --> A[Spring Boot modular monolith]
  A --> DB[(PostgreSQL)]
  A -- after commit --> M[Email: Mailpit locally<br/>provider TBD]
```

Modules (`backend/src/main/java/com/mananivaas`): `common` (errors, security, paging, util), `identity`
(users, login, tokens, password reset), `tenancy` (apartments, blocks, flats, settings, platform admin),
`membership` (roles, permissions, memberships, flat occupancy, invitations, `/me`), `imports`, `audit`,
`notifications`. Billing, payments, cashbook, expenses, water, reporting, subscription arrive in M2–M4.

Request path for tenant routes: `CorrelationIdFilter` → Spring Security (JWT: HS256, issuer, audience, expiry)
→ `TenantAccessInterceptor` (active membership, suspended = read-only) → controller → service
(`TenantAccess.require(permission)`) → tenant-scoped repository.

## ER diagram (V1 migration)

```mermaid
erDiagram
  apartments ||--o{ memberships : has
  apartments ||--o{ blocks : has
  apartments ||--o{ flats : has
  users ||--o{ memberships : holds
  users ||--o{ refresh_tokens : has
  users ||--o{ password_reset_tokens : has
  blocks ||--o{ flats : "contains (apartment_id, block_id)"
  flats ||--o{ flat_members : "occupied by (apartment_id, flat_id)"
  memberships ||--o{ flat_members : "(apartment_id, membership_id)"
  memberships ||--o{ invitations : "(apartment_id, membership_id)"
  flats ||--o{ flat_opening_balances : "migrated arrears"
  import_batches ||--o{ flat_opening_balances : source
  apartments ||--o{ import_batches : has
  apartments ||--o{ audit_events : "logs (nullable for platform)"
  apartments ||--o{ outbox_events : queues

  apartments { uuid id PK; text code UK; text status; text default_locale; bigint version }
  users { uuid id PK; text email UK; text mobile UK; text password_hash; text status; text platform_role }
  memberships { uuid id PK; uuid apartment_id FK; uuid user_id FK; text role; text status }
  flats { uuid id PK; uuid apartment_id FK; uuid block_id; text flat_code; numeric area_sqft }
  flat_members { uuid id PK; uuid flat_id; uuid membership_id; text relationship; date start_date; date end_date; bool billing_responsible }
  invitations { uuid id PK; text token_hash UK; text channel; text delivery_status; timestamptz expires_at }
  flat_opening_balances { uuid id PK; numeric amount; date as_of_date; text source }
```

Every tenant table has `UNIQUE (apartment_id, id)` so children reference parents by composite key; a
partial unique index allows only one open billing-responsible occupant per flat.
