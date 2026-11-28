-- Admin MFA (spec §8: "admin MFA before production"): TOTP (RFC 6238) with one-time recovery codes.
-- The TOTP secret is stored AES-GCM encrypted with a key from configuration, never in plain text.
ALTER TABLE users
    ADD COLUMN mfa_enabled         boolean NOT NULL DEFAULT false,
    ADD COLUMN mfa_secret_enc      text,
    ADD COLUMN mfa_pending_enc     text,
    ADD COLUMN mfa_enabled_at      timestamptz,
    ADD COLUMN mfa_last_step       bigint,
    ADD CONSTRAINT ck_users_mfa CHECK (mfa_enabled = false OR mfa_secret_enc IS NOT NULL);

-- One-time recovery codes (hashed). A used code stays recorded.
CREATE TABLE mfa_recovery_codes (
    id          uuid PRIMARY KEY,
    user_id     uuid        NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    code_hash   varchar(64) NOT NULL,
    used_at     timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_mfa_recovery_codes UNIQUE (user_id, code_hash)
);

-- Second login step: issued after a correct password, single use, short-lived, attempt-limited.
CREATE TABLE mfa_challenges (
    id          uuid PRIMARY KEY,
    user_id     uuid        NOT NULL REFERENCES users (id) ON DELETE RESTRICT,
    token_hash  varchar(64) NOT NULL,
    expires_at  timestamptz NOT NULL,
    attempts    integer     NOT NULL DEFAULT 0,
    consumed_at timestamptz,
    created_at  timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT uq_mfa_challenges_hash UNIQUE (token_hash)
);
CREATE INDEX ix_mfa_challenges_user ON mfa_challenges (user_id);

-- Refreshed access tokens keep the authentication strength of the original login.
ALTER TABLE refresh_tokens ADD COLUMN mfa boolean NOT NULL DEFAULT false;
