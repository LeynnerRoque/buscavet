-- Migração não destrutiva para revogação de sessões no servidor (PostgreSQL / H2 compatível)
-- Armazena apenas o identificador único da sessão (UUID ou SHA-256 para legados), nunca tokens em texto puro.

CREATE TABLE IF NOT EXISTS revoked_sessions (
    id BIGSERIAL PRIMARY KEY,
    session_id VARCHAR(128) NOT NULL,
    account_id BIGINT NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_revoked_sessions_sid ON revoked_sessions (session_id);
CREATE INDEX IF NOT EXISTS idx_revoked_sessions_account ON revoked_sessions (account_id);
CREATE INDEX IF NOT EXISTS idx_revoked_sessions_expires ON revoked_sessions (expires_at);
