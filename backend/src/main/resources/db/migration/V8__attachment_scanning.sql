-- Malware scanning of uploads (security review item B, ADR-0013). Files wait in NOT_SCANNED until the scanner
-- (ClamAV clamd) reports CLEAN or INFECTED; repeated scanner errors end in SCAN_FAILED for staff review.
-- Infected content is deleted; only the metadata and the signature name are kept.
ALTER TABLE attachments DROP CONSTRAINT ck_attachments_scan;
ALTER TABLE attachments ADD CONSTRAINT ck_attachments_scan
    CHECK (scan_status IN ('NOT_SCANNED', 'CLEAN', 'INFECTED', 'SCAN_FAILED'));

ALTER TABLE attachments
    ADD COLUMN scan_attempts  integer      NOT NULL DEFAULT 0,
    ADD COLUMN next_scan_at   timestamptz,
    ADD COLUMN scanned_at     timestamptz,
    ADD COLUMN scan_signature varchar(200);

CREATE INDEX ix_attachments_scan_due ON attachments (next_scan_at NULLS FIRST, created_at)
    WHERE scan_status = 'NOT_SCANNED';
