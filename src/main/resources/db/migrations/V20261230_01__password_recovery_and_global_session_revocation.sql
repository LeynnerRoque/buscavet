-- BuscaVet Versioned Migration: V20261230_01 — Password Recovery Tokens, Global Session Credentials Version & Outbox Expiry
-- Compatible with PostgreSQL 14+ and H2 (non-destructive, idempotent, preserves all existing accounts and hashes).

-- 1. Global per-account session revocation version (incremented atomically on password reset)
ALTER TABLE vet_accounts
    ADD COLUMN IF NOT EXISTS credentials_version BIGINT NOT NULL DEFAULT 1;

-- 2. One-time password reset tokens (stores exclusively SHA-256 hex hash, never raw token)
CREATE TABLE IF NOT EXISTS password_reset_tokens (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    invalidated_at TIMESTAMPTZ,
    request_ip VARCHAR(64),
    CONSTRAINT fk_prt_user FOREIGN KEY (user_id) REFERENCES vet_accounts (id) ON DELETE CASCADE,
    CONSTRAINT uk_prt_token_hash UNIQUE (token_hash),
    CONSTRAINT chk_prt_valid_window CHECK (expires_at > created_at)
);

CREATE INDEX IF NOT EXISTS idx_prt_user_active
    ON password_reset_tokens (user_id, used_at, invalidated_at, expires_at);

CREATE INDEX IF NOT EXISTS idx_prt_expires_at
    ON password_reset_tokens (expires_at);

-- 3. Optional delivery expiration timestamp on email_outbox (prevents delivering expired password reset links)
ALTER TABLE email_outbox
    ADD COLUMN IF NOT EXISTS expires_at TIMESTAMPTZ;
