-- Shared rate limiting (security review item C, ADR-0014): one counter per key and minute, shared by every backend
-- instance. Keys are SHA-256 hashes (they contain identifiers such as emails); rows older than a few minutes are purged.
CREATE TABLE rate_limit_buckets (
    key_hash     varchar(64) NOT NULL,
    window_start timestamptz NOT NULL,
    hits         integer     NOT NULL,
    CONSTRAINT pk_rate_limit_buckets PRIMARY KEY (key_hash, window_start)
);
CREATE INDEX ix_rate_limit_buckets_window ON rate_limit_buckets (window_start);
