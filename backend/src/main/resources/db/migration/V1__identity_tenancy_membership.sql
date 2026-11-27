-- M1: identity, tenancy, membership, flats, imports, audit.
-- Conventions: UUID ids, timestamptz (UTC), tenant-owned tables carry apartment_id NOT NULL and
-- UNIQUE (apartment_id, id) so children can use composite tenant foreign keys. Deletes RESTRICT.

CREATE TABLE apartments (
    id              uuid PRIMARY KEY,
    name            varchar(200) NOT NULL,
    code            varchar(40)  NOT NULL,
    address         varchar(500),
    timezone        varchar(64)  NOT NULL DEFAULT 'Asia/Kolkata',
    status          varchar(20)  NOT NULL DEFAULT 'ACTIVE',
    default_locale  varchar(10)  NOT NULL DEFAULT 'en-IN',
    version         bigint       NOT NULL DEFAULT 0,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      uuid,
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT uq_apartments_code UNIQUE (code),
    CONSTRAINT ck_apartments_status CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    CONSTRAINT ck_apartments_locale CHECK (default_locale IN ('en-IN', 'te-IN')),
    CONSTRAINT ck_apartments_code CHECK (code ~ '^[A-Z0-9-]{2,40}$')
);

CREATE TABLE users (
    id              uuid PRIMARY KEY,
    full_name       varchar(200) NOT NULL,
    email           varchar(254),
    mobile          varchar(20),
    password_hash   varchar(100),
    status          varchar(20)  NOT NULL DEFAULT 'INVITED',
    locale          varchar(10)  NOT NULL DEFAULT 'en-IN',
    platform_role   varchar(20),
    version         bigint       NOT NULL DEFAULT 0,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    updated_at      timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_users_identity CHECK (email IS NOT NULL OR mobile IS NOT NULL),
    CONSTRAINT ck_users_email_normalized CHECK (email IS NULL OR email = lower(btrim(email))),
    CONSTRAINT ck_users_mobile CHECK (mobile IS NULL OR mobile ~ '^\+91[6-9][0-9]{9}$'),
    CONSTRAINT ck_users_status CHECK (status IN ('INVITED', 'ACTIVE', 'DISABLED')),
    CONSTRAINT ck_users_locale CHECK (locale IN ('en-IN', 'te-IN')),
    CONSTRAINT ck_users_platform_role CHECK (platform_role IS NULL OR platform_role = 'SUPER_ADMIN')
);
CREATE UNIQUE INDEX uq_users_email ON users (email) WHERE email IS NOT NULL;
CREATE UNIQUE INDEX uq_users_mobile ON users (mobile) WHERE mobile IS NOT NULL;

CREATE TABLE refresh_tokens (
    id              uuid PRIMARY KEY,
    user_id         uuid        NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    family_id       uuid        NOT NULL,
    token_hash      varchar(64) NOT NULL,
    expires_at      timestamptz NOT NULL,
    created_at      timestamptz NOT NULL DEFAULT now(),
    rotated_at      timestamptz,
    revoked_at      timestamptz,
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash)
);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);
CREATE INDEX ix_refresh_tokens_family ON refresh_tokens (family_id);

CREATE TABLE password_reset_tokens (
    id              uuid PRIMARY KEY,
    user_id         uuid        NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    token_hash      varchar(64) NOT NULL,
    expires_at      timestamptz NOT NULL,
    consumed_at     timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_password_reset_hash UNIQUE (token_hash)
);

CREATE TABLE memberships (
    id              uuid PRIMARY KEY,
    apartment_id    uuid        NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    user_id         uuid        NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    role            varchar(30) NOT NULL,
    status          varchar(20) NOT NULL DEFAULT 'INVITED',
    version         bigint      NOT NULL DEFAULT 0,
    created_at      timestamptz NOT NULL DEFAULT now(),
    created_by      uuid,
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_memberships_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_memberships_tenant_user_role UNIQUE (apartment_id, user_id, role),
    CONSTRAINT ck_memberships_role CHECK (role IN ('APARTMENT_ADMIN', 'TREASURER', 'RESIDENT')),
    CONSTRAINT ck_memberships_status CHECK (status IN ('INVITED', 'ACTIVE', 'REVOKED'))
);
CREATE INDEX ix_memberships_user ON memberships (user_id, status);

CREATE TABLE blocks (
    id              uuid PRIMARY KEY,
    apartment_id    uuid        NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    code            varchar(20) NOT NULL,
    name            varchar(100),
    version         bigint      NOT NULL DEFAULT 0,
    created_at      timestamptz NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_blocks_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_blocks_tenant_code UNIQUE (apartment_id, code)
);

CREATE TABLE flats (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    block_id        uuid,
    flat_code       varchar(20)   NOT NULL,
    area_sqft       numeric(10,2),
    active          boolean       NOT NULL DEFAULT true,
    version         bigint        NOT NULL DEFAULT 0,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    updated_at      timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT uq_flats_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_flats_block FOREIGN KEY (apartment_id, block_id)
        REFERENCES blocks (apartment_id, id) ON DELETE RESTRICT,
    CONSTRAINT ck_flats_area CHECK (area_sqft IS NULL OR area_sqft > 0)
);
-- A flat code is unique within its block, and within the society when there is no block.
CREATE UNIQUE INDEX uq_flats_tenant_block_code ON flats (apartment_id, block_id, flat_code) WHERE block_id IS NOT NULL;
CREATE UNIQUE INDEX uq_flats_tenant_code_noblock ON flats (apartment_id, flat_code) WHERE block_id IS NULL;

CREATE TABLE flat_members (
    id                  uuid PRIMARY KEY,
    apartment_id        uuid        NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    flat_id             uuid        NOT NULL,
    membership_id       uuid        NOT NULL,
    relationship        varchar(20) NOT NULL,
    start_date          date        NOT NULL,
    end_date            date,
    billing_responsible boolean     NOT NULL DEFAULT false,
    version             bigint      NOT NULL DEFAULT 0,
    created_at          timestamptz NOT NULL DEFAULT now(),
    created_by          uuid,
    CONSTRAINT uq_flat_members_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_flat_members_flat FOREIGN KEY (apartment_id, flat_id)
        REFERENCES flats (apartment_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_flat_members_membership FOREIGN KEY (apartment_id, membership_id)
        REFERENCES memberships (apartment_id, id) ON DELETE RESTRICT,
    CONSTRAINT ck_flat_members_relationship CHECK (relationship IN ('OWNER', 'TENANT', 'FAMILY')),
    CONSTRAINT ck_flat_members_dates CHECK (end_date IS NULL OR end_date >= start_date)
);
CREATE INDEX ix_flat_members_membership ON flat_members (apartment_id, membership_id);
CREATE INDEX ix_flat_members_flat ON flat_members (apartment_id, flat_id);
-- At most one open-ended billing-responsible occupant per flat.
CREATE UNIQUE INDEX uq_flat_members_billing_responsible
    ON flat_members (apartment_id, flat_id) WHERE billing_responsible AND end_date IS NULL;

CREATE TABLE invitations (
    id              uuid PRIMARY KEY,
    apartment_id    uuid         NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    membership_id   uuid         NOT NULL,
    user_id         uuid         NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    token_hash      varchar(64)  NOT NULL,
    channel         varchar(10)  NOT NULL,
    delivery_status varchar(20)  NOT NULL DEFAULT 'PENDING',
    expires_at      timestamptz  NOT NULL,
    consumed_at     timestamptz,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_invitations_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_invitations_hash UNIQUE (token_hash),
    CONSTRAINT fk_invitations_membership FOREIGN KEY (apartment_id, membership_id)
        REFERENCES memberships (apartment_id, id) ON DELETE RESTRICT,
    CONSTRAINT ck_invitations_channel CHECK (channel IN ('EMAIL', 'MOBILE')),
    CONSTRAINT ck_invitations_delivery CHECK (delivery_status IN ('PENDING', 'SENT', 'FAILED', 'NO_PROVIDER'))
);

-- Migrated arrears captured at onboarding. Kept separate from monthly billing; converted to
-- ARREARS invoices by the billing module (M2). Immutable once recorded; corrections are new rows.
CREATE TABLE flat_opening_balances (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    flat_id         uuid          NOT NULL,
    amount          numeric(19,2) NOT NULL,
    as_of_date      date          NOT NULL,
    source          varchar(20)   NOT NULL,
    import_id       uuid,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_flat_opening_balances_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_flat_opening_balances_flat FOREIGN KEY (apartment_id, flat_id)
        REFERENCES flats (apartment_id, id) ON DELETE RESTRICT,
    CONSTRAINT ck_flat_opening_balances_amount CHECK (amount > 0),
    CONSTRAINT ck_flat_opening_balances_source CHECK (source IN ('IMPORT', 'MANUAL'))
);

CREATE TABLE import_batches (
    id              uuid PRIMARY KEY,
    apartment_id    uuid         NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    kind            varchar(30)  NOT NULL,
    file_name       varchar(255) NOT NULL,
    file_hash       varchar(64)  NOT NULL,
    status          varchar(20)  NOT NULL,
    total_rows      integer      NOT NULL,
    error_rows      integer      NOT NULL,
    rows_json       jsonb        NOT NULL,
    errors_json     jsonb        NOT NULL,
    version         bigint       NOT NULL DEFAULT 0,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      uuid,
    committed_at    timestamptz,
    committed_by    uuid,
    CONSTRAINT uq_import_batches_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT ck_import_batches_kind CHECK (kind IN ('FLATS_MEMBERS')),
    CONSTRAINT ck_import_batches_status CHECK (status IN ('PREVIEWED', 'COMMITTED', 'FAILED'))
);
CREATE INDEX ix_import_batches_tenant ON import_batches (apartment_id, created_at DESC);

ALTER TABLE flat_opening_balances
    ADD CONSTRAINT fk_flat_opening_balances_import FOREIGN KEY (apartment_id, import_id)
        REFERENCES import_batches (apartment_id, id) ON DELETE RESTRICT;

CREATE TABLE audit_events (
    id              uuid PRIMARY KEY,
    apartment_id    uuid REFERENCES apartments (id) ON DELETE RESTRICT,
    actor_user_id   uuid,
    action          varchar(80)  NOT NULL,
    entity_type     varchar(60)  NOT NULL,
    entity_id       uuid,
    changes         jsonb,
    occurred_at     timestamptz  NOT NULL DEFAULT now(),
    correlation_id  varchar(64)
);
CREATE INDEX ix_audit_events_tenant_time ON audit_events (apartment_id, occurred_at DESC);

-- Transactional outbox (used for notifications now, webhooks/reminders later).
CREATE TABLE outbox_events (
    id              uuid PRIMARY KEY,
    apartment_id    uuid REFERENCES apartments (id) ON DELETE RESTRICT,
    type            varchar(60)  NOT NULL,
    payload         jsonb        NOT NULL,
    status          varchar(20)  NOT NULL DEFAULT 'PENDING',
    attempts        integer      NOT NULL DEFAULT 0,
    retry_at        timestamptz  NOT NULL DEFAULT now(),
    last_error      varchar(500),
    created_at      timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING', 'DONE', 'DEAD'))
);
CREATE INDEX ix_outbox_pending ON outbox_events (status, retry_at) WHERE status = 'PENDING';
