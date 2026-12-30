-- WARNING: Only execute in staging/recovery if rolling back V20261230_01.
-- Preserves all existing vet_accounts rows and password hashes.

DROP TABLE IF EXISTS password_reset_tokens;

ALTER TABLE email_outbox
    DROP COLUMN IF EXISTS expires_at;

ALTER TABLE vet_accounts
    DROP COLUMN IF EXISTS credentials_version;
