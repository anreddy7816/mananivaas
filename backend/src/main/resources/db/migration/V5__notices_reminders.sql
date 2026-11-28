-- M5: bilingual notices, due/overdue reminders with opt-out, and a deduplicated notification delivery log.

-- Reminders are off until an administrator enables them (spec §2: configurable schedule).
-- Offsets are days relative to the due date: -3 = three days before, 3 = three days after.
ALTER TABLE apartments
    ADD COLUMN reminders_enabled boolean     NOT NULL DEFAULT false,
    ADD COLUMN reminder_offsets  varchar(60) NOT NULL DEFAULT '-3,3,10',
    ADD CONSTRAINT ck_apartments_reminder_offsets CHECK (reminder_offsets ~ '^-?[0-9]{1,2}(,-?[0-9]{1,2}){0,5}$');

-- Residents may opt out of payment reminders (not of security email such as password reset).
ALTER TABLE users ADD COLUMN reminders_opt_out boolean NOT NULL DEFAULT false;

-- ---------------------------------------------------------------------------------------------
CREATE TABLE notices (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    title_en        varchar(150)  NOT NULL,
    body_en         varchar(4000) NOT NULL,
    title_te        varchar(150),
    body_te         varchar(4000),
    status          varchar(20)   NOT NULL,
    publish_at      timestamptz,
    published_by    uuid,
    archived_at     timestamptz,
    email_residents boolean       NOT NULL DEFAULT false,
    version         bigint        NOT NULL DEFAULT 0,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid          NOT NULL,
    CONSTRAINT uq_notices_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT ck_notices_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    CONSTRAINT ck_notices_te_pair CHECK ((title_te IS NULL) = (body_te IS NULL)),
    CONSTRAINT ck_notices_published CHECK (status = 'DRAFT' OR (publish_at IS NOT NULL AND published_by IS NOT NULL))
);
CREATE INDEX ix_notices_tenant_status ON notices (apartment_id, status, publish_at DESC);

-- ---------------------------------------------------------------------------------------------
-- One row per intended message. dedupe_key makes queuing idempotent (the same reminder or notice email
-- is never sent twice). Payload holds ids and amounts only; addresses are resolved at send time.
CREATE TABLE notification_jobs (
    id                 uuid PRIMARY KEY,
    apartment_id       uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    recipient_user_id  uuid          NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    flat_id            uuid,
    channel            varchar(20)   NOT NULL,
    template_key       varchar(40)   NOT NULL,
    locale             varchar(10)   NOT NULL,
    dedupe_key         varchar(200)  NOT NULL,
    payload            jsonb         NOT NULL,
    status             varchar(20)   NOT NULL,
    attempts           integer       NOT NULL DEFAULT 0,
    retry_at           timestamptz   NOT NULL DEFAULT now(),
    last_error         varchar(200),
    sent_at            timestamptz,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    created_by         uuid,
    CONSTRAINT uq_notification_jobs_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_notification_jobs_dedupe UNIQUE (apartment_id, dedupe_key),
    CONSTRAINT fk_notification_jobs_flat FOREIGN KEY (apartment_id, flat_id) REFERENCES flats (apartment_id, id),
    CONSTRAINT ck_notification_jobs_channel CHECK (channel IN ('EMAIL')),
    CONSTRAINT ck_notification_jobs_template CHECK (template_key IN ('DUES_REMINDER', 'NOTICE_PUBLISHED')),
    CONSTRAINT ck_notification_jobs_status CHECK (status IN ('PENDING', 'SENT', 'SKIPPED', 'FAILED', 'DEAD'))
);
CREATE INDEX ix_notification_jobs_due ON notification_jobs (retry_at) WHERE status IN ('PENDING', 'FAILED');
CREATE INDEX ix_notification_jobs_tenant ON notification_jobs (apartment_id, created_at DESC);
