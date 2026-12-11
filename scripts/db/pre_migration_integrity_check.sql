-- ============================================================================
-- BuscaVet — Auditoria Somente Leitura Pré-Migração Flyway V2 (PostgreSQL)
-- Execute este script ANTES de aplicar V2 em ambientes PostgreSQL pré-existentes.
-- ZERO alterações ou exclusões são executadas por este script.
-- ============================================================================

-- 1. Perfis profissionais órfãos (account_id inexistente em vet_accounts)
SELECT 'ORPHAN_VET_PROFILES' AS check_name, COUNT(*) AS affected_rows
FROM vet_profiles vp
LEFT JOIN vet_accounts va ON va.id = vp.account_id
WHERE va.id IS NULL;

-- 2. Solicitações de atendimento órfãs (vet_profile_id inexistente em vet_profiles)
SELECT 'ORPHAN_SERVICE_REQUESTS' AS check_name, COUNT(*) AS affected_rows
FROM vet_service_requests sr
LEFT JOIN vet_profiles vp ON vp.id = sr.vet_profile_id
WHERE vp.id IS NULL;

-- 3. Registros em vets com owner_account_id inexistente em vet_accounts
SELECT 'ORPHAN_VETS_OWNER' AS check_name, COUNT(*) AS affected_rows
FROM vets v
LEFT JOIN vet_accounts va ON va.id = v.owner_account_id
WHERE v.owner_account_id IS NOT NULL AND va.id IS NULL;

-- 4. Vínculos órfãos em vet_specialties (vet_id ou specialty_id inexistentes)
SELECT 'ORPHAN_VET_SPECIALTIES_VET' AS check_name, COUNT(*) AS affected_rows
FROM vet_specialties vs
LEFT JOIN vets v ON v.id = vs.vet_id
WHERE v.id IS NULL;

SELECT 'ORPHAN_VET_SPECIALTIES_SPEC' AS check_name, COUNT(*) AS affected_rows
FROM vet_specialties vs
LEFT JOIN specialties s ON s.id = vs.specialty_id
WHERE s.id IS NULL;

-- 5. Duplicidades de e-mail em vet_accounts (case-insensitive)
SELECT 'DUPLICATE_ACCOUNT_EMAILS' AS check_name, COUNT(*) AS affected_groups
FROM (
    SELECT LOWER(email)
    FROM vet_accounts
    GROUP BY LOWER(email)
    HAVING COUNT(*) > 1
) dup;

-- 6. Duplicidades de account_id em vet_profiles
SELECT 'DUPLICATE_PROFILE_ACCOUNTS' AS check_name, COUNT(*) AS affected_groups
FROM (
    SELECT account_id
    FROM vet_profiles
    GROUP BY account_id
    HAVING COUNT(*) > 1
) dup;
