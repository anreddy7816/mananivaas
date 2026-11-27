-- M2: financial accounts, append-only cashbook, billing rules, invoices, manual payments,
-- allocations, idempotency keys. Money is NUMERIC(19,2), INR only.

ALTER TABLE apartments
    ADD COLUMN payment_maker_checker boolean NOT NULL DEFAULT false;

-- Opening balances are converted to ARREARS invoices exactly once.
ALTER TABLE flat_opening_balances ADD COLUMN converted_invoice_id uuid;

-- ---------------------------------------------------------------------------------------------
-- Per-tenant document numbering (invoices, payments). Row-locked increment.
CREATE TABLE document_sequences (
    apartment_id uuid        NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    kind         varchar(20) NOT NULL,
    next_value   bigint      NOT NULL DEFAULT 1,
    PRIMARY KEY (apartment_id, kind),
    CONSTRAINT ck_document_sequences_kind CHECK (kind IN ('INVOICE', 'PAYMENT', 'TRANSFER'))
);

-- Retry-safe mutations: same key + same request hash returns the stored response; different hash -> 409.
CREATE TABLE idempotency_keys (
    apartment_id    uuid         NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    scope           varchar(60)  NOT NULL,
    idem_key        varchar(100) NOT NULL,
    request_hash    varchar(64)  NOT NULL,
    response_status integer,
    response_body   jsonb,
    created_by      uuid,
    created_at      timestamptz  NOT NULL DEFAULT now(),
    PRIMARY KEY (apartment_id, scope, idem_key)
);

-- ---------------------------------------------------------------------------------------------
CREATE TABLE financial_accounts (
    id               uuid PRIMARY KEY,
    apartment_id     uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    name             varchar(100)  NOT NULL,
    type             varchar(20)   NOT NULL,
    masked_details   varchar(40),
    opening_date     date          NOT NULL,
    opening_balance  numeric(19,2) NOT NULL,
    active           boolean       NOT NULL DEFAULT true,
    version          bigint        NOT NULL DEFAULT 0,
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid,
    CONSTRAINT uq_financial_accounts_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_financial_accounts_tenant_name UNIQUE (apartment_id, name),
    CONSTRAINT ck_financial_accounts_type CHECK (type IN ('BANK', 'CASH', 'CLEARING')),
    CONSTRAINT ck_financial_accounts_opening CHECK (opening_balance >= 0),
    -- only masked details (e.g. "XXXX1234") are ever stored
    CONSTRAINT ck_financial_accounts_masked CHECK (masked_details IS NULL OR masked_details ~ '^X{4}[0-9]{4}$')
);

CREATE TABLE account_transfers (
    id               uuid PRIMARY KEY,
    apartment_id     uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    number           varchar(30)   NOT NULL,
    from_account_id  uuid          NOT NULL,
    to_account_id    uuid          NOT NULL,
    amount           numeric(19,2) NOT NULL,
    transfer_date    date          NOT NULL,
    reference        varchar(100),
    created_at       timestamptz   NOT NULL DEFAULT now(),
    created_by       uuid,
    CONSTRAINT uq_account_transfers_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_account_transfers_number UNIQUE (apartment_id, number),
    CONSTRAINT fk_account_transfers_from FOREIGN KEY (apartment_id, from_account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT fk_account_transfers_to FOREIGN KEY (apartment_id, to_account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT ck_account_transfers_amount CHECK (amount > 0),
    CONSTRAINT ck_account_transfers_accounts CHECK (from_account_id <> to_account_id)
);

-- Append-only ledger of actual cash movements per account. Balance = SUM(amount).
CREATE TABLE cashbook_entries (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    account_id      uuid          NOT NULL,
    source_type     varchar(30)   NOT NULL,
    source_id       uuid          NOT NULL,
    event_kind      varchar(30)   NOT NULL,
    amount          numeric(19,2) NOT NULL,
    effective_date  date          NOT NULL,
    reversal_of     uuid,
    description     varchar(200),
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_cashbook_entries_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_cashbook_entries_account FOREIGN KEY (apartment_id, account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT fk_cashbook_entries_reversal FOREIGN KEY (apartment_id, reversal_of) REFERENCES cashbook_entries (apartment_id, id),
    CONSTRAINT uq_cashbook_entries_source UNIQUE (apartment_id, source_type, source_id, event_kind, account_id),
    CONSTRAINT ck_cashbook_entries_source CHECK (source_type IN ('ACCOUNT_OPENING', 'PAYMENT', 'TRANSFER')),
    CONSTRAINT ck_cashbook_entries_kind CHECK (event_kind IN ('OPENING_BALANCE', 'RECEIPT', 'RECEIPT_REVERSAL', 'TRANSFER_OUT', 'TRANSFER_IN')),
    CONSTRAINT ck_cashbook_entries_amount CHECK (amount <> 0 OR event_kind = 'OPENING_BALANCE')
);
CREATE INDEX ix_cashbook_entries_account_date ON cashbook_entries (apartment_id, account_id, effective_date);

CREATE FUNCTION forbid_cashbook_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'cashbook_entries is append-only; record a reversal instead' USING ERRCODE = 'P0001';
END;
$$;
CREATE TRIGGER trg_cashbook_entries_append_only
    BEFORE UPDATE OR DELETE ON cashbook_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_cashbook_mutation();

-- ---------------------------------------------------------------------------------------------
CREATE TABLE billing_rules (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    calculation     varchar(10)   NOT NULL,
    amount          numeric(19,2),
    rate_per_sqft   numeric(12,4),
    due_day         smallint      NOT NULL,
    late_fee_enabled boolean      NOT NULL DEFAULT false,
    effective_from  date          NOT NULL,
    effective_to    date,
    rule_version    integer       NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_billing_rules_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_billing_rules_tenant_version UNIQUE (apartment_id, rule_version),
    CONSTRAINT ck_billing_rules_calc CHECK (
        (calculation = 'FIXED' AND amount > 0 AND rate_per_sqft IS NULL)
        OR (calculation = 'AREA' AND rate_per_sqft > 0 AND amount IS NULL)),
    CONSTRAINT ck_billing_rules_due_day CHECK (due_day BETWEEN 1 AND 31),
    CONSTRAINT ck_billing_rules_period_start CHECK (EXTRACT(DAY FROM effective_from) = 1),
    CONSTRAINT ck_billing_rules_range CHECK (effective_to IS NULL OR effective_to >= effective_from),
    CONSTRAINT ck_billing_rules_no_late_fee CHECK (late_fee_enabled = false) -- late fees need explicit approval (spec §2)
);

CREATE TABLE billing_runs (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    period          date          NOT NULL,
    invoice_type    varchar(20)   NOT NULL,
    rule_id         uuid,
    invoices_created integer      NOT NULL,
    total_amount    numeric(19,2) NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_billing_runs_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_billing_runs_rule FOREIGN KEY (apartment_id, rule_id) REFERENCES billing_rules (apartment_id, id)
);

CREATE TABLE invoices (
    id                 uuid PRIMARY KEY,
    apartment_id       uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    flat_id            uuid          NOT NULL,
    period             date          NOT NULL,
    type               varchar(20)   NOT NULL,
    number             varchar(30)   NOT NULL,
    issue_date         date          NOT NULL,
    due_date           date          NOT NULL,
    total              numeric(19,2) NOT NULL,
    adjustments_total  numeric(19,2) NOT NULL DEFAULT 0,
    paid_total         numeric(19,2) NOT NULL DEFAULT 0,
    status             varchar(20)   NOT NULL,
    rule_snapshot      jsonb         NOT NULL,
    responsible_membership_id uuid,
    billing_run_id     uuid,
    version            bigint        NOT NULL DEFAULT 0,
    created_at         timestamptz   NOT NULL DEFAULT now(),
    created_by         uuid,
    CONSTRAINT uq_invoices_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_invoices_number UNIQUE (apartment_id, number),
    CONSTRAINT uq_invoices_flat_period_type UNIQUE (apartment_id, flat_id, period, type),
    CONSTRAINT fk_invoices_flat FOREIGN KEY (apartment_id, flat_id) REFERENCES flats (apartment_id, id),
    CONSTRAINT fk_invoices_membership FOREIGN KEY (apartment_id, responsible_membership_id) REFERENCES memberships (apartment_id, id),
    CONSTRAINT fk_invoices_run FOREIGN KEY (apartment_id, billing_run_id) REFERENCES billing_runs (apartment_id, id),
    CONSTRAINT ck_invoices_type CHECK (type IN ('MAINTENANCE', 'ARREARS')),
    CONSTRAINT ck_invoices_status CHECK (status IN ('ISSUED', 'PARTIALLY_PAID', 'PAID')),
    CONSTRAINT ck_invoices_period CHECK (EXTRACT(DAY FROM period) = 1),
    CONSTRAINT ck_invoices_total CHECK (total > 0),
    CONSTRAINT ck_invoices_amounts CHECK (paid_total >= 0 AND total + adjustments_total >= 0
                                          AND paid_total <= total + adjustments_total)
);
CREATE INDEX ix_invoices_tenant_flat ON invoices (apartment_id, flat_id, due_date);
CREATE INDEX ix_invoices_tenant_period ON invoices (apartment_id, period, type);

ALTER TABLE flat_opening_balances
    ADD CONSTRAINT fk_flat_opening_balances_invoice FOREIGN KEY (apartment_id, converted_invoice_id)
        REFERENCES invoices (apartment_id, id);

CREATE TABLE invoice_items (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    invoice_id      uuid          NOT NULL,
    description_key varchar(60)   NOT NULL,
    amount          numeric(19,2) NOT NULL,
    type            varchar(20)   NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_invoice_items_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_invoice_items_invoice FOREIGN KEY (apartment_id, invoice_id) REFERENCES invoices (apartment_id, id),
    CONSTRAINT ck_invoice_items_type CHECK (type IN ('CHARGE')),
    CONSTRAINT ck_invoice_items_amount CHECK (amount > 0)
);

CREATE TABLE invoice_adjustments (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    invoice_id      uuid          NOT NULL,
    amount          numeric(19,2) NOT NULL,
    reason          varchar(500)  NOT NULL,
    approved_by     uuid          NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_invoice_adjustments_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_invoice_adjustments_invoice FOREIGN KEY (apartment_id, invoice_id) REFERENCES invoices (apartment_id, id),
    CONSTRAINT ck_invoice_adjustments_amount CHECK (amount <> 0)
);

-- ---------------------------------------------------------------------------------------------
CREATE TABLE payments (
    id                   uuid PRIMARY KEY,
    apartment_id         uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    flat_id              uuid          NOT NULL,
    number               varchar(30)   NOT NULL,
    amount               numeric(19,2) NOT NULL,
    currency             varchar(3)    NOT NULL DEFAULT 'INR',
    method               varchar(20)   NOT NULL,
    status               varchar(30)   NOT NULL,
    reference            varchar(100),
    reference_normalized varchar(100),
    paid_on              date          NOT NULL,
    account_id           uuid          NOT NULL,
    evidence_note        varchar(500),
    unallocated_amount   numeric(19,2) NOT NULL DEFAULT 0,
    recorded_by          uuid          NOT NULL,
    confirmed_by         uuid,
    confirmed_at         timestamptz,
    rejection_reason     varchar(500),
    version              bigint        NOT NULL DEFAULT 0,
    created_at           timestamptz   NOT NULL DEFAULT now(),
    created_by           uuid,
    CONSTRAINT uq_payments_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_payments_number UNIQUE (apartment_id, number),
    CONSTRAINT fk_payments_flat FOREIGN KEY (apartment_id, flat_id) REFERENCES flats (apartment_id, id),
    CONSTRAINT fk_payments_account FOREIGN KEY (apartment_id, account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT ck_payments_amount CHECK (amount > 0),
    CONSTRAINT ck_payments_currency CHECK (currency = 'INR'),
    CONSTRAINT ck_payments_method CHECK (method IN ('CASH', 'UPI', 'BANK_TRANSFER', 'CHEQUE')),
    CONSTRAINT ck_payments_status CHECK (status IN ('PENDING_CONFIRMATION', 'CONFIRMED', 'REJECTED', 'REVERSED')),
    CONSTRAINT ck_payments_unallocated CHECK (unallocated_amount >= 0 AND unallocated_amount <= amount),
    CONSTRAINT ck_payments_evidence CHECK (reference IS NOT NULL OR evidence_note IS NOT NULL),
    CONSTRAINT ck_payments_confirmed CHECK (status <> 'CONFIRMED' OR (confirmed_by IS NOT NULL AND confirmed_at IS NOT NULL))
);
-- The same UPI ref / UTR / cheque number cannot be recorded twice (unless the earlier one was rejected).
CREATE UNIQUE INDEX uq_payments_reference ON payments (apartment_id, method, reference_normalized)
    WHERE reference_normalized IS NOT NULL AND status <> 'REJECTED';
CREATE INDEX ix_payments_tenant_flat ON payments (apartment_id, flat_id, paid_on DESC);
CREATE INDEX ix_payments_tenant_status ON payments (apartment_id, status);

CREATE TABLE payment_allocations (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    payment_id      uuid          NOT NULL,
    invoice_id      uuid          NOT NULL,
    amount          numeric(19,2) NOT NULL,
    status          varchar(20)   NOT NULL,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_payment_allocations_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_payment_allocations_payment FOREIGN KEY (apartment_id, payment_id) REFERENCES payments (apartment_id, id),
    CONSTRAINT fk_payment_allocations_invoice FOREIGN KEY (apartment_id, invoice_id) REFERENCES invoices (apartment_id, id),
    CONSTRAINT ck_payment_allocations_amount CHECK (amount > 0),
    CONSTRAINT ck_payment_allocations_status CHECK (status IN ('PLANNED', 'APPLIED', 'VOIDED', 'REVERSED'))
);
CREATE INDEX ix_payment_allocations_payment ON payment_allocations (apartment_id, payment_id);
CREATE INDEX ix_payment_allocations_invoice ON payment_allocations (apartment_id, invoice_id);
