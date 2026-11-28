-- M4: vendors, expense categories, expenses with maker-checker approval, expense payments,
-- tanker deliveries, private attachments, monthly statements with versions. Money NUMERIC(19,2), INR only.

-- Expense approval by a different person (spec §2). Default on; provisional until the owner confirms (spec §13).
ALTER TABLE apartments ADD COLUMN expense_maker_checker boolean NOT NULL DEFAULT true;

ALTER TABLE document_sequences DROP CONSTRAINT ck_document_sequences_kind;
ALTER TABLE document_sequences ADD CONSTRAINT ck_document_sequences_kind
    CHECK (kind IN ('INVOICE', 'PAYMENT', 'TRANSFER', 'RECEIPT', 'ORDER', 'EXPENSE'));

-- ---------------------------------------------------------------------------------------------
CREATE TABLE vendors (
    id              uuid PRIMARY KEY,
    apartment_id    uuid         NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    name            varchar(150) NOT NULL,
    contact         varchar(150),
    active          boolean      NOT NULL DEFAULT true,
    version         bigint       NOT NULL DEFAULT 0,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_vendors_tenant_id UNIQUE (apartment_id, id)
);
CREATE UNIQUE INDEX uq_vendors_tenant_name ON vendors (apartment_id, lower(name));

CREATE TABLE expense_categories (
    id              uuid PRIMARY KEY,
    apartment_id    uuid         NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    code            varchar(30)  NOT NULL,
    label_en        varchar(100) NOT NULL,
    label_te        varchar(100) NOT NULL,
    water           boolean      NOT NULL DEFAULT false,
    active          boolean      NOT NULL DEFAULT true,
    version         bigint       NOT NULL DEFAULT 0,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_expense_categories_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_expense_categories_code UNIQUE (apartment_id, code),
    CONSTRAINT ck_expense_categories_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,29}$')
);

-- Default categories for existing societies (new societies get them at onboarding).
INSERT INTO expense_categories (id, apartment_id, code, label_en, label_te, water)
SELECT gen_random_uuid(), a.id, d.code, d.label_en, d.label_te, d.water
FROM apartments a CROSS JOIN (VALUES
    ('WATER_TANKER', 'Water tanker', 'నీటి ట్యాంకర్', true),
    ('ELECTRICITY', 'Electricity (common areas)', 'విద్యుత్ (ఉమ్మడి ప్రాంతాలు)', false),
    ('STAFF_SALARY', 'Staff salaries', 'సిబ్బంది జీతాలు', false),
    ('HOUSEKEEPING', 'Housekeeping', 'శుభ్రత', false),
    ('SECURITY', 'Security', 'భద్రత', false),
    ('LIFT', 'Lift maintenance', 'లిఫ్ట్ నిర్వహణ', false),
    ('REPAIRS', 'Repairs and maintenance', 'మరమ్మతులు మరియు నిర్వహణ', false),
    ('BANK_CHARGES', 'Bank charges', 'బ్యాంక్ ఛార్జీలు', false),
    ('OTHER', 'Other', 'ఇతర', false)
) AS d (code, label_en, label_te, water);

-- ---------------------------------------------------------------------------------------------
-- Draft -> submitted -> approved -> (partially) paid, or rejected. Approval and payment are separate events.
-- Corrections: payments are reversed (never deleted) and an unpaid expense can be voided with a reason.
CREATE TABLE expenses (
    id               uuid PRIMARY KEY,
    apartment_id     uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    number           varchar(30)   NOT NULL,
    category_id      uuid          NOT NULL,
    vendor_id        uuid,
    payee_name       varchar(150),
    incurred_date    date          NOT NULL,
    amount           numeric(19,2) NOT NULL,
    description      varchar(300)  NOT NULL,
    notes            varchar(1000),
    status           varchar(20)   NOT NULL,
    paid_total       numeric(19,2) NOT NULL DEFAULT 0,
    submitted_by     uuid,
    submitted_at     timestamptz,
    approved_by      uuid,
    approved_at      timestamptz,
    decision_reason  varchar(500),
    version          bigint        NOT NULL DEFAULT 0,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid          NOT NULL,
    CONSTRAINT uq_expenses_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_expenses_number UNIQUE (apartment_id, number),
    CONSTRAINT fk_expenses_category FOREIGN KEY (apartment_id, category_id) REFERENCES expense_categories (apartment_id, id),
    CONSTRAINT fk_expenses_vendor FOREIGN KEY (apartment_id, vendor_id) REFERENCES vendors (apartment_id, id),
    CONSTRAINT ck_expenses_amount CHECK (amount > 0),
    CONSTRAINT ck_expenses_paid CHECK (paid_total >= 0 AND paid_total <= amount),
    CONSTRAINT ck_expenses_payee CHECK (vendor_id IS NOT NULL OR payee_name IS NOT NULL),
    CONSTRAINT ck_expenses_status CHECK (status IN ('DRAFT', 'SUBMITTED', 'APPROVED', 'PARTIALLY_PAID', 'PAID', 'REJECTED', 'VOIDED')),
    CONSTRAINT ck_expenses_approved CHECK (status NOT IN ('APPROVED', 'PARTIALLY_PAID', 'PAID')
                                           OR (approved_by IS NOT NULL AND approved_at IS NOT NULL))
);
CREATE INDEX ix_expenses_tenant_date ON expenses (apartment_id, incurred_date DESC);
CREATE INDEX ix_expenses_tenant_status ON expenses (apartment_id, status);

CREATE TABLE expense_payments (
    id               uuid PRIMARY KEY,
    apartment_id     uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    expense_id       uuid          NOT NULL,
    account_id       uuid          NOT NULL,
    amount           numeric(19,2) NOT NULL,
    paid_on          date          NOT NULL,
    method           varchar(20)   NOT NULL,
    reference        varchar(100),
    status           varchar(20)   NOT NULL,
    reversal_reason  varchar(500),
    reversed_by      uuid,
    reversed_at      timestamptz,
    version          bigint        NOT NULL DEFAULT 0,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid          NOT NULL,
    CONSTRAINT uq_expense_payments_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_expense_payments_expense FOREIGN KEY (apartment_id, expense_id) REFERENCES expenses (apartment_id, id),
    CONSTRAINT fk_expense_payments_account FOREIGN KEY (apartment_id, account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT ck_expense_payments_amount CHECK (amount > 0),
    CONSTRAINT ck_expense_payments_method CHECK (method IN ('CASH', 'UPI', 'BANK_TRANSFER', 'CHEQUE')),
    CONSTRAINT ck_expense_payments_status CHECK (status IN ('PAID', 'REVERSED')),
    CONSTRAINT ck_expense_payments_reference CHECK (method = 'CASH' OR reference IS NOT NULL)
);
CREATE INDEX ix_expense_payments_expense ON expense_payments (apartment_id, expense_id);

-- Litres and supplier are required; unit price is derived (amount / litres), never stored.
CREATE TABLE tanker_deliveries (
    id               uuid PRIMARY KEY,
    apartment_id     uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    expense_id       uuid          NOT NULL,
    vendor_id        uuid          NOT NULL,
    litres           integer       NOT NULL,
    delivery_date    date          NOT NULL,
    vehicle_ref      varchar(30),
    version          bigint        NOT NULL DEFAULT 0,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid,
    CONSTRAINT uq_tanker_deliveries_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_tanker_deliveries_expense UNIQUE (apartment_id, expense_id),
    CONSTRAINT fk_tanker_deliveries_expense FOREIGN KEY (apartment_id, expense_id) REFERENCES expenses (apartment_id, id),
    CONSTRAINT fk_tanker_deliveries_vendor FOREIGN KEY (apartment_id, vendor_id) REFERENCES vendors (apartment_id, id),
    CONSTRAINT ck_tanker_deliveries_litres CHECK (litres > 0 AND litres <= 100000)
);
CREATE INDEX ix_tanker_deliveries_date ON tanker_deliveries (apartment_id, delivery_date);

-- ---------------------------------------------------------------------------------------------
-- Private evidence files. Content lives in a separate table (object storage later); downloads are
-- authorized per request. Only RESIDENTS-visibility files of approved expenses are shown to residents.
CREATE TABLE attachments (
    id               uuid PRIMARY KEY,
    apartment_id     uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    owner_type       varchar(20)   NOT NULL,
    owner_id         uuid          NOT NULL,
    file_name        varchar(150)  NOT NULL,
    mime             varchar(50)   NOT NULL,
    size_bytes       integer       NOT NULL,
    checksum         varchar(64)   NOT NULL,
    visibility       varchar(20)   NOT NULL,
    scan_status      varchar(20)   NOT NULL,
    version          bigint        NOT NULL DEFAULT 0,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid,
    CONSTRAINT uq_attachments_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT ck_attachments_owner CHECK (owner_type IN ('EXPENSE')),
    CONSTRAINT ck_attachments_mime CHECK (mime IN ('application/pdf', 'image/jpeg', 'image/png')),
    CONSTRAINT ck_attachments_size CHECK (size_bytes > 0 AND size_bytes <= 2097152),
    CONSTRAINT ck_attachments_visibility CHECK (visibility IN ('PRIVATE', 'RESIDENTS')),
    CONSTRAINT ck_attachments_scan CHECK (scan_status IN ('NOT_SCANNED', 'CLEAN', 'INFECTED'))
);
CREATE INDEX ix_attachments_owner ON attachments (apartment_id, owner_type, owner_id);

CREATE TABLE attachment_contents (
    attachment_id    uuid  PRIMARY KEY,
    apartment_id     uuid  NOT NULL,
    content          bytea NOT NULL,
    CONSTRAINT fk_attachment_contents_attachment FOREIGN KEY (apartment_id, attachment_id) REFERENCES attachments (apartment_id, id)
);

-- ---------------------------------------------------------------------------------------------
ALTER TABLE cashbook_entries DROP CONSTRAINT ck_cashbook_entries_source;
ALTER TABLE cashbook_entries ADD CONSTRAINT ck_cashbook_entries_source
    CHECK (source_type IN ('ACCOUNT_OPENING', 'PAYMENT', 'TRANSFER', 'REVERSAL', 'SETTLEMENT', 'EXPENSE_PAYMENT'));
ALTER TABLE cashbook_entries DROP CONSTRAINT ck_cashbook_entries_kind;
ALTER TABLE cashbook_entries ADD CONSTRAINT ck_cashbook_entries_kind
    CHECK (event_kind IN ('OPENING_BALANCE', 'RECEIPT', 'RECEIPT_REVERSAL', 'TRANSFER_OUT', 'TRANSFER_IN',
                          'REFUND', 'CHARGEBACK', 'GATEWAY_FEE', 'SETTLEMENT_OUT', 'SETTLEMENT_IN',
                          'EXPENSE_PAYMENT', 'EXPENSE_PAYMENT_REVERSAL'));

-- ---------------------------------------------------------------------------------------------
-- Month-end statements. Each lock creates a new immutable version with its snapshot; reopening
-- marks the current version REOPENED (kept) so a new version can be locked. One current version per period.
CREATE TABLE monthly_statements (
    id               uuid PRIMARY KEY,
    apartment_id     uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    period           date          NOT NULL,
    version          integer       NOT NULL,
    status           varchar(20)   NOT NULL,
    snapshot_json    jsonb         NOT NULL,
    closing_total    numeric(19,2) NOT NULL,
    locked_by        uuid          NOT NULL,
    locked_at        timestamptz   NOT NULL,
    published_by     uuid,
    published_at     timestamptz,
    reopened_by      uuid,
    reopened_at      timestamptz,
    reopen_reason    varchar(500),
    row_version      bigint        NOT NULL DEFAULT 0,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid,
    CONSTRAINT uq_monthly_statements_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_monthly_statements_version UNIQUE (apartment_id, period, version),
    CONSTRAINT ck_monthly_statements_period CHECK (EXTRACT(DAY FROM period) = 1),
    CONSTRAINT ck_monthly_statements_status CHECK (status IN ('LOCKED', 'PUBLISHED', 'REOPENED')),
    CONSTRAINT ck_monthly_statements_reopen CHECK (status <> 'REOPENED' OR (reopen_reason IS NOT NULL AND reopened_by IS NOT NULL))
);
CREATE UNIQUE INDEX uq_monthly_statements_current ON monthly_statements (apartment_id, period) WHERE status <> 'REOPENED';
