-- M6: allow Razorpay (sandbox) as a payment provider next to the mock. Credentials are never stored here:
-- gateway_accounts.secret_ref names the configuration entry that holds them. New Razorpay links start
-- PENDING_VERIFICATION and only the platform super admin can activate them after KYC / direct-settlement checks.
ALTER TABLE gateway_accounts DROP CONSTRAINT ck_gateway_accounts_provider;
ALTER TABLE gateway_accounts ADD CONSTRAINT ck_gateway_accounts_provider CHECK (provider IN ('MOCK', 'RAZORPAY'));

ALTER TABLE gateway_accounts ADD COLUMN verified_by uuid;
ALTER TABLE gateway_accounts ADD COLUMN verified_at timestamptz;
ALTER TABLE gateway_accounts ADD CONSTRAINT ck_gateway_accounts_verified
    CHECK (provider = 'MOCK' OR status <> 'ACTIVE' OR (verified_by IS NOT NULL AND verified_at IS NOT NULL));
