-- M3: payment provider boundary (mock only), payment orders, durable webhook events, receipts,
-- reversals/refunds, settlements, bank statement import and reconciliation.
-- Money is NUMERIC(19,2), INR only. All tenant tables use composite (apartment_id, id) foreign keys.

ALTER TABLE document_sequences DROP CONSTRAINT ck_document_sequences_kind;
ALTER TABLE document_sequences ADD CONSTRAINT ck_document_sequences_kind
    CHECK (kind IN ('INVOICE', 'PAYMENT', 'TRANSFER', 'RECEIPT', 'ORDER'));

-- ---------------------------------------------------------------------------------------------
-- Trusted mapping provider merchant reference -> society. Webhooks resolve their tenant only here.
-- Secrets are never stored: secret_ref names an entry in a secret manager (null for the mock).
CREATE TABLE gateway_accounts (
    id                     uuid PRIMARY KEY,
    apartment_id           uuid         NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    provider               varchar(20)  NOT NULL,
    merchant_ref           varchar(100) NOT NULL,
    status                 varchar(30)  NOT NULL,
    clearing_account_id    uuid         NOT NULL,
    settlement_account_id  uuid         NOT NULL,
    secret_ref             varchar(200),
    version                bigint       NOT NULL DEFAULT 0,
    created_at             timestamptz  NOT NULL DEFAULT now(),
    created_by             uuid,
    CONSTRAINT uq_gateway_accounts_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_gateway_accounts_merchant UNIQUE (provider, merchant_ref),
    CONSTRAINT fk_gateway_accounts_clearing FOREIGN KEY (apartment_id, clearing_account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT fk_gateway_accounts_settlement FOREIGN KEY (apartment_id, settlement_account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT ck_gateway_accounts_provider CHECK (provider IN ('MOCK')),
    CONSTRAINT ck_gateway_accounts_status CHECK (status IN ('PENDING_VERIFICATION', 'ACTIVE', 'SUSPENDED')),
    CONSTRAINT ck_gateway_accounts_accounts CHECK (clearing_account_id <> settlement_account_id)
);
CREATE UNIQUE INDEX uq_gateway_accounts_active ON gateway_accounts (apartment_id, provider) WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------------------------------------
-- An intent to pay online. The server computes and fixes the amount; only a verified provider
-- event (webhook or server-side fetch) can turn it into a payment.
CREATE TABLE payment_orders (
    id                  uuid PRIMARY KEY,
    apartment_id        uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    number              varchar(30)   NOT NULL,
    flat_id             uuid          NOT NULL,
    gateway_account_id  uuid          NOT NULL,
    provider            varchar(20)   NOT NULL,
    amount              numeric(19,2) NOT NULL,
    currency            varchar(3)    NOT NULL DEFAULT 'INR',
    invoice_ids         jsonb         NOT NULL,
    status              varchar(20)   NOT NULL,
    external_order_id   varchar(100),
    idempotency_key     varchar(100)  NOT NULL,
    request_hash        varchar(64)   NOT NULL,
    failure_reason      varchar(200),
    expires_at          timestamptz   NOT NULL,
    paid_at             timestamptz,
    version             bigint        NOT NULL DEFAULT 0,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    created_by          uuid          NOT NULL,
    CONSTRAINT uq_payment_orders_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_payment_orders_number UNIQUE (apartment_id, number),
    CONSTRAINT uq_payment_orders_idem UNIQUE (apartment_id, created_by, idempotency_key),
    CONSTRAINT uq_payment_orders_external UNIQUE (provider, external_order_id),
    CONSTRAINT fk_payment_orders_flat FOREIGN KEY (apartment_id, flat_id) REFERENCES flats (apartment_id, id),
    CONSTRAINT fk_payment_orders_gateway FOREIGN KEY (apartment_id, gateway_account_id) REFERENCES gateway_accounts (apartment_id, id),
    CONSTRAINT ck_payment_orders_amount CHECK (amount > 0),
    CONSTRAINT ck_payment_orders_currency CHECK (currency = 'INR'),
    CONSTRAINT ck_payment_orders_status CHECK (status IN ('CREATED', 'PAID', 'FAILED', 'EXPIRED'))
);
CREATE INDEX ix_payment_orders_tenant_flat ON payment_orders (apartment_id, flat_id, created_at DESC);
CREATE INDEX ix_payment_orders_open ON payment_orders (status, created_at) WHERE status IN ('CREATED', 'FAILED');

-- ---------------------------------------------------------------------------------------------
-- Payments: online captures, refunds.
ALTER TABLE payments
    ADD COLUMN order_id            uuid,
    ADD COLUMN provider            varchar(20),
    ADD COLUMN external_payment_id varchar(100),
    ADD COLUMN refunded_amount     numeric(19,2) NOT NULL DEFAULT 0,
    ADD CONSTRAINT fk_payments_order FOREIGN KEY (apartment_id, order_id) REFERENCES payment_orders (apartment_id, id);

ALTER TABLE payments DROP CONSTRAINT ck_payments_method;
ALTER TABLE payments ADD CONSTRAINT ck_payments_method CHECK (method IN ('CASH', 'UPI', 'BANK_TRANSFER', 'CHEQUE', 'ONLINE'));
ALTER TABLE payments DROP CONSTRAINT ck_payments_status;
ALTER TABLE payments ADD CONSTRAINT ck_payments_status
    CHECK (status IN ('PENDING_CONFIRMATION', 'CONFIRMED', 'REJECTED', 'REVERSED', 'PARTIALLY_REFUNDED', 'REFUNDED'));
ALTER TABLE payments DROP CONSTRAINT ck_payments_unallocated;
ALTER TABLE payments ADD CONSTRAINT ck_payments_unallocated
    CHECK (refunded_amount >= 0 AND refunded_amount <= amount
           AND unallocated_amount >= 0 AND unallocated_amount <= amount - refunded_amount);
-- Online captures are confirmed by a verified provider event, not by a person.
ALTER TABLE payments DROP CONSTRAINT ck_payments_confirmed;
ALTER TABLE payments ADD CONSTRAINT ck_payments_confirmed
    CHECK (status <> 'CONFIRMED' OR (confirmed_at IS NOT NULL AND (confirmed_by IS NOT NULL OR method = 'ONLINE')));
ALTER TABLE payments ADD CONSTRAINT ck_payments_online
    CHECK ((method = 'ONLINE') = (provider IS NOT NULL AND external_payment_id IS NOT NULL AND order_id IS NOT NULL));
CREATE UNIQUE INDEX uq_payments_external ON payments (provider, external_payment_id) WHERE external_payment_id IS NOT NULL;

-- ---------------------------------------------------------------------------------------------
-- Refunds, chargebacks and manual reversals. Effects (allocations, cashbook) apply when PROCESSED.
CREATE TABLE payment_reversals (
    id                  uuid PRIMARY KEY,
    apartment_id        uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    payment_id          uuid          NOT NULL,
    type                varchar(20)   NOT NULL,
    amount              numeric(19,2) NOT NULL,
    status              varchar(20)   NOT NULL,
    external_ref        varchar(100),
    reason              varchar(500)  NOT NULL,
    processed_at        timestamptz,
    version             bigint        NOT NULL DEFAULT 0,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    created_by          uuid,
    CONSTRAINT uq_payment_reversals_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_payment_reversals_payment FOREIGN KEY (apartment_id, payment_id) REFERENCES payments (apartment_id, id),
    CONSTRAINT ck_payment_reversals_type CHECK (type IN ('REFUND', 'CHARGEBACK', 'MANUAL_REVERSAL')),
    CONSTRAINT ck_payment_reversals_status CHECK (status IN ('PENDING', 'PROCESSED', 'FAILED')),
    CONSTRAINT ck_payment_reversals_amount CHECK (amount > 0)
);
CREATE UNIQUE INDEX uq_payment_reversals_external ON payment_reversals (apartment_id, type, external_ref) WHERE external_ref IS NOT NULL;
CREATE INDEX ix_payment_reversals_payment ON payment_reversals (apartment_id, payment_id);

-- ---------------------------------------------------------------------------------------------
-- One receipt per payment, issued only on manual confirmation or verified capture.
CREATE TABLE receipts (
    id                  uuid PRIMARY KEY,
    apartment_id        uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    payment_id          uuid          NOT NULL,
    receipt_no          varchar(30)   NOT NULL,
    issued_at           timestamptz   NOT NULL,
    status              varchar(20)   NOT NULL,
    storage_key         varchar(200),
    version             bigint        NOT NULL DEFAULT 0,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    created_by          uuid,
    CONSTRAINT uq_receipts_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_receipts_number UNIQUE (apartment_id, receipt_no),
    CONSTRAINT uq_receipts_payment UNIQUE (apartment_id, payment_id),
    CONSTRAINT fk_receipts_payment FOREIGN KEY (apartment_id, payment_id) REFERENCES payments (apartment_id, id),
    CONSTRAINT ck_receipts_status CHECK (status IN ('ISSUED', 'PARTIALLY_REFUNDED', 'REVERSED'))
);

-- ---------------------------------------------------------------------------------------------
-- Durable provider events. Stored only after signature verification; processed idempotently.
-- apartment_id is filled from gateway_accounts (trusted mapping), never from the payload alone.
CREATE TABLE webhook_events (
    id                  uuid PRIMARY KEY,
    provider            varchar(20)   NOT NULL,
    external_event_id   varchar(100)  NOT NULL,
    event_type          varchar(60)   NOT NULL,
    merchant_ref        varchar(100),
    apartment_id        uuid REFERENCES apartments (id) ON DELETE RESTRICT,
    payload             jsonb         NOT NULL,
    payload_hash        varchar(64)   NOT NULL,
    source              varchar(20)   NOT NULL,
    status              varchar(20)   NOT NULL,
    attempts            integer       NOT NULL DEFAULT 0,
    next_attempt_at     timestamptz   NOT NULL DEFAULT now(),
    last_error          varchar(500),
    received_at         timestamptz   NOT NULL DEFAULT now(),
    processed_at        timestamptz,
    CONSTRAINT uq_webhook_events_external UNIQUE (provider, external_event_id),
    CONSTRAINT ck_webhook_events_source CHECK (source IN ('WEBHOOK', 'RECONCILIATION')),
    CONSTRAINT ck_webhook_events_status CHECK (status IN ('RECEIVED', 'PROCESSED', 'IGNORED', 'RETRY', 'NEEDS_REVIEW', 'DEAD'))
);
CREATE INDEX ix_webhook_events_due ON webhook_events (next_attempt_at) WHERE status IN ('RECEIVED', 'RETRY');
CREATE INDEX ix_webhook_events_tenant ON webhook_events (apartment_id, received_at DESC);

-- ---------------------------------------------------------------------------------------------
-- Provider settlements: gross captures - fees - refunds = net paid to the society bank account.
CREATE TABLE settlements (
    id                      uuid PRIMARY KEY,
    apartment_id            uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    gateway_account_id      uuid          NOT NULL,
    provider                varchar(20)   NOT NULL,
    external_settlement_id  varchar(100)  NOT NULL,
    gross                   numeric(19,2) NOT NULL,
    fees                    numeric(19,2) NOT NULL,
    refunds                 numeric(19,2) NOT NULL,
    net                     numeric(19,2) NOT NULL,
    settled_on              date          NOT NULL,
    account_id              uuid          NOT NULL,
    status                  varchar(20)   NOT NULL,
    issues                  jsonb         NOT NULL DEFAULT '[]'::jsonb,
    version                 bigint        NOT NULL DEFAULT 0,
    created_at              timestamptz   NOT NULL DEFAULT now(),
    created_by              uuid,
    CONSTRAINT uq_settlements_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_settlements_external UNIQUE (provider, external_settlement_id),
    CONSTRAINT fk_settlements_gateway FOREIGN KEY (apartment_id, gateway_account_id) REFERENCES gateway_accounts (apartment_id, id),
    CONSTRAINT fk_settlements_account FOREIGN KEY (apartment_id, account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT ck_settlements_amounts CHECK (gross >= 0 AND fees >= 0 AND refunds >= 0),
    CONSTRAINT ck_settlements_status CHECK (status IN ('RECORDED', 'DISCREPANCY'))
);

CREATE TABLE settlement_items (
    id                  uuid PRIMARY KEY,
    apartment_id        uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    settlement_id       uuid          NOT NULL,
    kind                varchar(20)   NOT NULL,
    payment_id          uuid,
    reversal_id         uuid,
    amount              numeric(19,2) NOT NULL,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    created_by          uuid,
    CONSTRAINT uq_settlement_items_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_settlement_items_settlement FOREIGN KEY (apartment_id, settlement_id) REFERENCES settlements (apartment_id, id),
    CONSTRAINT fk_settlement_items_payment FOREIGN KEY (apartment_id, payment_id) REFERENCES payments (apartment_id, id),
    CONSTRAINT fk_settlement_items_reversal FOREIGN KEY (apartment_id, reversal_id) REFERENCES payment_reversals (apartment_id, id),
    CONSTRAINT ck_settlement_items_kind CHECK ((kind = 'PAYMENT' AND payment_id IS NOT NULL AND reversal_id IS NULL)
                                            OR (kind = 'REFUND' AND reversal_id IS NOT NULL AND payment_id IS NULL)),
    CONSTRAINT ck_settlement_items_amount CHECK (amount > 0)
);
-- A capture or a refund is settled at most once.
CREATE UNIQUE INDEX uq_settlement_items_payment ON settlement_items (apartment_id, payment_id) WHERE payment_id IS NOT NULL;
CREATE UNIQUE INDEX uq_settlement_items_reversal ON settlement_items (apartment_id, reversal_id) WHERE reversal_id IS NOT NULL;

-- ---------------------------------------------------------------------------------------------
-- Cashbook: refunds, chargebacks, gateway fees and clearing -> bank settlement movements.
ALTER TABLE cashbook_entries DROP CONSTRAINT ck_cashbook_entries_source;
ALTER TABLE cashbook_entries ADD CONSTRAINT ck_cashbook_entries_source
    CHECK (source_type IN ('ACCOUNT_OPENING', 'PAYMENT', 'TRANSFER', 'REVERSAL', 'SETTLEMENT'));
ALTER TABLE cashbook_entries DROP CONSTRAINT ck_cashbook_entries_kind;
ALTER TABLE cashbook_entries ADD CONSTRAINT ck_cashbook_entries_kind
    CHECK (event_kind IN ('OPENING_BALANCE', 'RECEIPT', 'RECEIPT_REVERSAL', 'TRANSFER_OUT', 'TRANSFER_IN',
                          'REFUND', 'CHARGEBACK', 'GATEWAY_FEE', 'SETTLEMENT_OUT', 'SETTLEMENT_IN'));

-- ---------------------------------------------------------------------------------------------
-- Bank statement import (CSV with explicit column mapping) and reconciliation.
CREATE TABLE bank_imports (
    id              uuid PRIMARY KEY,
    apartment_id    uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    account_id      uuid          NOT NULL,
    file_name       varchar(255)  NOT NULL,
    file_hash       varchar(64)   NOT NULL,
    mapping         jsonb         NOT NULL,
    raw_rows        jsonb         NOT NULL,
    total_rows      integer       NOT NULL,
    error_rows      integer       NOT NULL,
    duplicate_rows  integer       NOT NULL DEFAULT 0,
    status          varchar(20)   NOT NULL,
    committed_at    timestamptz,
    committed_by    uuid,
    version         bigint        NOT NULL DEFAULT 0,
    created_at      timestamptz   NOT NULL DEFAULT now(),
    created_by      uuid,
    CONSTRAINT uq_bank_imports_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT fk_bank_imports_account FOREIGN KEY (apartment_id, account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT ck_bank_imports_status CHECK (status IN ('PREVIEWED', 'COMMITTED'))
);
-- The same statement file cannot be committed twice to one account.
CREATE UNIQUE INDEX uq_bank_imports_file ON bank_imports (apartment_id, account_id, file_hash) WHERE status = 'COMMITTED';

CREATE TABLE bank_statement_lines (
    id                  uuid PRIMARY KEY,
    apartment_id        uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    import_id           uuid          NOT NULL,
    account_id          uuid          NOT NULL,
    line_no             integer       NOT NULL,
    txn_date            date          NOT NULL,
    amount              numeric(19,2) NOT NULL,
    bank_ref            varchar(100),
    description         varchar(300),
    fingerprint         varchar(64)   NOT NULL,
    matching_status     varchar(20)   NOT NULL,
    suggested_entry_id  uuid,
    ignore_reason       varchar(300),
    version             bigint        NOT NULL DEFAULT 0,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    created_by          uuid,
    CONSTRAINT uq_bank_statement_lines_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_bank_statement_lines_fingerprint UNIQUE (apartment_id, account_id, fingerprint),
    CONSTRAINT fk_bank_statement_lines_import FOREIGN KEY (apartment_id, import_id) REFERENCES bank_imports (apartment_id, id),
    CONSTRAINT fk_bank_statement_lines_account FOREIGN KEY (apartment_id, account_id) REFERENCES financial_accounts (apartment_id, id),
    CONSTRAINT fk_bank_statement_lines_suggested FOREIGN KEY (apartment_id, suggested_entry_id) REFERENCES cashbook_entries (apartment_id, id),
    CONSTRAINT ck_bank_statement_lines_amount CHECK (amount <> 0),
    CONSTRAINT ck_bank_statement_lines_status CHECK (matching_status IN ('UNMATCHED', 'SUGGESTED', 'AMBIGUOUS', 'MATCHED', 'IGNORED'))
);
CREATE INDEX ix_bank_statement_lines_status ON bank_statement_lines (apartment_id, account_id, matching_status);

CREATE TABLE reconciliation_matches (
    id                  uuid PRIMARY KEY,
    apartment_id        uuid          NOT NULL REFERENCES apartments (id) ON DELETE RESTRICT,
    bank_line_id        uuid          NOT NULL,
    cashbook_entry_id   uuid          NOT NULL,
    matched_amount      numeric(19,2) NOT NULL,
    approved_by         uuid          NOT NULL,
    created_at          timestamptz   NOT NULL DEFAULT now(),
    created_by          uuid,
    CONSTRAINT uq_reconciliation_matches_tenant_id UNIQUE (apartment_id, id),
    CONSTRAINT uq_reconciliation_matches_entry UNIQUE (apartment_id, cashbook_entry_id),
    CONSTRAINT fk_reconciliation_matches_line FOREIGN KEY (apartment_id, bank_line_id) REFERENCES bank_statement_lines (apartment_id, id),
    CONSTRAINT fk_reconciliation_matches_entry FOREIGN KEY (apartment_id, cashbook_entry_id) REFERENCES cashbook_entries (apartment_id, id),
    CONSTRAINT ck_reconciliation_matches_amount CHECK (matched_amount <> 0)
);
CREATE INDEX ix_reconciliation_matches_line ON reconciliation_matches (apartment_id, bank_line_id);

-- Outbox is now also used for receipt notifications.
CREATE INDEX ix_outbox_events_type ON outbox_events (type, status);
