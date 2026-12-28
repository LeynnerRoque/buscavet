-- Migração não destrutiva para precificação por modalidade e acréscimos de valores nos atendimentos
-- Compatível com PostgreSQL 14+ e H2 (modo PostgreSQL)

-- 1. Preços fixos por modalidade no perfil do veterinário
ALTER TABLE vet_profiles ADD COLUMN IF NOT EXISTS clinic_price NUMERIC(10, 2);
ALTER TABLE vet_profiles ADD COLUMN IF NOT EXISTS home_visit_price NUMERIC(10, 2);

-- 2. Snapshot imutável de preço original contratado e valor final fechado no atendimento
ALTER TABLE vet_service_requests ADD COLUMN IF NOT EXISTS original_price NUMERIC(10, 2);
ALTER TABLE vet_service_requests ADD COLUMN IF NOT EXISTS final_price NUMERIC(10, 2);

-- 3. Tabela de solicitações de acréscimo de valor por atendimento
CREATE TABLE IF NOT EXISTS service_request_price_adjustments (
    id BIGSERIAL PRIMARY KEY,
    service_request_id BIGINT NOT NULL REFERENCES vet_service_requests (id),
    requested_by_vet_account_id BIGINT NOT NULL,
    amount NUMERIC(10, 2) NOT NULL,
    description VARCHAR(500) NOT NULL,
    justification VARCHAR(600) NOT NULL,
    status VARCHAR(20) NOT NULL,
    requested_at TIMESTAMP WITH TIME ZONE NOT NULL,
    responded_at TIMESTAMP WITH TIME ZONE,
    responded_by_account_id BIGINT,
    version BIGINT DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_srpa_request_id ON service_request_price_adjustments (service_request_id);
CREATE INDEX IF NOT EXISTS idx_srpa_request_status ON service_request_price_adjustments (service_request_id, status);
