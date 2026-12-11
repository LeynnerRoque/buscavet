-- ============================================================================
-- BuscaVet — Flyway V2: Integridade Referencial (FKs) e Índices de Segurança
-- ATENÇÃO: Em bancos PostgreSQL pré-existentes, execute previamente o script
-- somente leitura scripts/db/pre_migration_integrity_check.sql antes de aplicar V2.
-- Esta migração NUNCA exclui dados automaticamente.
-- ============================================================================

-- Garante tabelas/colunas introduzidas no hardening mesmo quando V1 foi pulada via baseline-version=1
CREATE TABLE IF NOT EXISTS revoked_session_tokens (
    jti VARCHAR(64) PRIMARY KEY,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked_at TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Garante coluna owner_account_id em bancos legados criados antes do hardening (BV-SEC-004)
ALTER TABLE vets ADD COLUMN IF NOT EXISTS owner_account_id BIGINT;

-- Índices operacionais e de segurança
CREATE INDEX IF NOT EXISTS idx_vet_est_lat_lng ON veterinary_establishments (latitude, longitude);
CREATE INDEX IF NOT EXISTS idx_vet_est_type ON veterinary_establishments (type);
CREATE INDEX IF NOT EXISTS idx_vet_est_open24h ON veterinary_establishments (open_24_hours);
CREATE INDEX IF NOT EXISTS idx_vet_accounts_provider_subject ON vet_accounts (provider, provider_subject);
CREATE INDEX IF NOT EXISTS idx_vet_profiles_account_id ON vet_profiles (account_id);
CREATE INDEX IF NOT EXISTS idx_vet_service_requests_profile_id ON vet_service_requests (vet_profile_id);
CREATE INDEX IF NOT EXISTS idx_revoked_tokens_expires_at ON revoked_session_tokens (expires_at);
CREATE INDEX IF NOT EXISTS idx_vets_owner_account_id ON vets (owner_account_id);

-- Chaves Estrangeiras com regras explícitas de domínio (idempotentes):
-- 1. Perfil profissional pertence exclusivamente a uma conta: ON DELETE CASCADE
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_vet_profiles_account'
          AND conrelid = 'vet_profiles'::regclass
    ) THEN
        ALTER TABLE vet_profiles
            ADD CONSTRAINT fk_vet_profiles_account
            FOREIGN KEY (account_id) REFERENCES vet_accounts (id)
            ON DELETE CASCADE ON UPDATE NO ACTION;
    END IF;
END
$$;

-- 2. Solicitações de atendimento pertencem ao perfil profissional: ON DELETE CASCADE
--    Alinhado à exclusão transacional em VetAccountManagementService#deleteMyProfile
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_vet_service_requests_profile'
          AND conrelid = 'vet_service_requests'::regclass
    ) THEN
        ALTER TABLE vet_service_requests
            ADD CONSTRAINT fk_vet_service_requests_profile
            FOREIGN KEY (vet_profile_id) REFERENCES vet_profiles (id)
            ON DELETE CASCADE ON UPDATE NO ACTION;
    END IF;
END
$$;

-- 3. Diretório legado vets pode manter registros sem conta associada (seeds): ON DELETE SET NULL
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_vets_owner_account'
          AND conrelid = 'vets'::regclass
    ) THEN
        ALTER TABLE vets
            ADD CONSTRAINT fk_vets_owner_account
            FOREIGN KEY (owner_account_id) REFERENCES vet_accounts (id)
            ON DELETE SET NULL ON UPDATE NO ACTION;
    END IF;
END
$$;

-- 4. Associação N:N vet_specialties: CASCADE no vet, RESTRICT na especialidade em uso
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_vet_specialties_vet'
          AND conrelid = 'vet_specialties'::regclass
    ) THEN
        ALTER TABLE vet_specialties
            ADD CONSTRAINT fk_vet_specialties_vet
            FOREIGN KEY (vet_id) REFERENCES vets (id)
            ON DELETE CASCADE ON UPDATE NO ACTION;
    END IF;
END
$$;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1
        FROM pg_constraint
        WHERE conname = 'fk_vet_specialties_specialty'
          AND conrelid = 'vet_specialties'::regclass
    ) THEN
        ALTER TABLE vet_specialties
            ADD CONSTRAINT fk_vet_specialties_specialty
            FOREIGN KEY (specialty_id) REFERENCES specialties (id)
            ON DELETE RESTRICT ON UPDATE NO ACTION;
    END IF;
END
$$;