-- Migração não destrutiva — Fase 1 Hardening de Segurança (BV-AUD-002)
-- Adiciona propriedade de conta (owner_account_id) na tabela legada vets para controle de acesso por proprietário.
-- Compatível com PostgreSQL 14+ e H2.

ALTER TABLE vets ADD COLUMN IF NOT EXISTS owner_account_id BIGINT;
CREATE INDEX IF NOT EXISTS idx_vets_owner_account ON vets (owner_account_id);
