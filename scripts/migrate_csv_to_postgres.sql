-- BuscaVet — Migração futura da base nacional CSV (OSM + Receita Federal CNPJ) para PostgreSQL + PostGIS
-- Preserva id, id_interno, osm_id, osm_type, external_id, cnpj, precisao_geografica e todos os campos da base nacional.
--
-- Execução exemplo (via psql):
--   psql "$DATABASE_URL" -f scripts/migrate_csv_to_postgres.sql

CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE IF NOT EXISTS veterinary_establishments (
    id BIGINT PRIMARY KEY,
    internal_id VARCHAR(64) NOT NULL UNIQUE,
    osm_id BIGINT,
    osm_type VARCHAR(16) CHECK (osm_type IS NULL OR osm_type IN ('node', 'way', 'relation')),
    external_id VARCHAR(64) NOT NULL UNIQUE,
    cnpj VARCHAR(20),
    name VARCHAR(255),
    type VARCHAR(32) NOT NULL,
    type_label VARCHAR(80),
    address VARCHAR(500),
    neighborhood VARCHAR(160),
    city VARCHAR(120),
    state VARCHAR(8),
    region VARCHAR(32),
    postal_code VARCHAR(16),
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    geo_precision VARCHAR(40),
    location GEOGRAPHY(POINT, 4326) GENERATED ALWAYS AS (
        ST_SetSRID(ST_MakePoint(longitude, latitude), 4326)::geography
    ) STORED,
    phone VARCHAR(160),
    email VARCHAR(180),
    website VARCHAR(400),
    whatsapp VARCHAR(160),
    opening_hours VARCHAR(500),
    open_24_hours BOOLEAN NOT NULL DEFAULT FALSE,
    emergency_care BOOLEAN NOT NULL DEFAULT FALSE,
    wild_animals_care BOOLEAN NOT NULL DEFAULT FALSE,
    exotic_animals_care BOOLEAN NOT NULL DEFAULT FALSE,
    surgery_service BOOLEAN NOT NULL DEFAULT FALSE,
    hospitalization_service BOOLEAN NOT NULL DEFAULT FALSE,
    specialties TEXT,
    services TEXT,
    crmv VARCHAR(64),
    data_source VARCHAR(180) NOT NULL,
    imported_at TIMESTAMPTZ NOT NULL,
    last_updated TIMESTAMPTZ NOT NULL,
    verification_status VARCHAR(40),
    possible_duplicate VARCHAR(255),
    state_origin VARCHAR(32),
    incomplete_fields VARCHAR(255)
);

CREATE INDEX IF NOT EXISTS idx_vet_est_location_gist
    ON veterinary_establishments USING GIST (location);

CREATE INDEX IF NOT EXISTS idx_vet_est_lat_lng
    ON veterinary_establishments (latitude, longitude);

CREATE INDEX IF NOT EXISTS idx_vet_est_state_city
    ON veterinary_establishments (state, city);

CREATE INDEX IF NOT EXISTS idx_vet_est_type_24h
    ON veterinary_establishments (type, open_24_hours);

CREATE INDEX IF NOT EXISTS idx_vet_est_osm
    ON veterinary_establishments (osm_type, osm_id)
    WHERE osm_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_vet_est_cnpj
    ON veterinary_establishments (cnpj)
    WHERE cnpj IS NOT NULL;

-- Tabela temporária de staging alinhada 1:1 com data/national/buscavet_estabelecimentos.csv
CREATE TEMP TABLE staging_buscavet_estabelecimentos (
    id TEXT,
    id_interno TEXT,
    osm_id TEXT,
    osm_type TEXT,
    external_id TEXT,
    cnpj TEXT,
    nome TEXT,
    tipo TEXT,
    tipo_descricao TEXT,
    endereco TEXT,
    bairro TEXT,
    municipio TEXT,
    uf TEXT,
    regiao TEXT,
    cep TEXT,
    latitude TEXT,
    longitude TEXT,
    precisao_geografica TEXT,
    telefone TEXT,
    email TEXT,
    website TEXT,
    whatsapp TEXT,
    horarios TEXT,
    funcionamento_24h TEXT,
    atendimento_emergencia TEXT,
    animais_silvestres TEXT,
    animais_exoticos TEXT,
    cirurgias TEXT,
    internacao TEXT,
    especialidades TEXT,
    servicos TEXT,
    crmv TEXT,
    fonte TEXT,
    data_importacao TEXT,
    data_atualizacao TEXT,
    status_verificacao TEXT,
    possivel_duplicidade TEXT,
    uf_origem TEXT,
    campos_incompletos TEXT
);

\copy staging_buscavet_estabelecimentos FROM 'data/national/buscavet_estabelecimentos.csv' WITH (FORMAT csv, HEADER true, ENCODING 'UTF8');

INSERT INTO veterinary_establishments (
    id, internal_id, osm_id, osm_type, external_id, cnpj,
    name, type, type_label, address, neighborhood, city, state, region, postal_code,
    latitude, longitude, geo_precision,
    phone, email, website, whatsapp, opening_hours,
    open_24_hours, emergency_care, wild_animals_care, exotic_animals_care,
    surgery_service, hospitalization_service,
    specialties, services, crmv,
    data_source, imported_at, last_updated,
    verification_status, possible_duplicate, state_origin, incomplete_fields
)
SELECT
    id::BIGINT,
    id_interno,
    NULLIF(osm_id, '')::BIGINT,
    NULLIF(osm_type, ''),
    external_id,
    NULLIF(cnpj, ''),
    NULLIF(nome, ''),
    tipo,
    NULLIF(tipo_descricao, ''),
    NULLIF(endereco, ''),
    NULLIF(bairro, ''),
    NULLIF(municipio, ''),
    NULLIF(uf, ''),
    NULLIF(regiao, ''),
    NULLIF(cep, ''),
    latitude::DOUBLE PRECISION,
    longitude::DOUBLE PRECISION,
    NULLIF(precisao_geografica, ''),
    NULLIF(telefone, ''),
    NULLIF(email, ''),
    NULLIF(website, ''),
    NULLIF(whatsapp, ''),
    NULLIF(horarios, ''),
    LOWER(COALESCE(funcionamento_24h, '')) = 'true',
    LOWER(COALESCE(atendimento_emergencia, '')) = 'true',
    LOWER(COALESCE(animais_silvestres, '')) = 'true',
    LOWER(COALESCE(animais_exoticos, '')) = 'true',
    LOWER(COALESCE(cirurgias, '')) = 'true',
    LOWER(COALESCE(internacao, '')) = 'true',
    NULLIF(especialidades, ''),
    NULLIF(servicos, ''),
    NULLIF(crmv, ''),
    fonte,
    data_importacao::TIMESTAMPTZ,
    COALESCE(NULLIF(data_atualizacao, '')::TIMESTAMPTZ, data_importacao::TIMESTAMPTZ),
    NULLIF(status_verificacao, ''),
    NULLIF(possivel_duplicidade, ''),
    NULLIF(uf_origem, ''),
    NULLIF(campos_incompletos, '')
FROM staging_buscavet_estabelecimentos
ON CONFLICT (external_id) DO UPDATE SET
    internal_id = EXCLUDED.internal_id,
    osm_id = EXCLUDED.osm_id,
    osm_type = EXCLUDED.osm_type,
    cnpj = EXCLUDED.cnpj,
    name = EXCLUDED.name,
    type = EXCLUDED.type,
    type_label = EXCLUDED.type_label,
    address = EXCLUDED.address,
    neighborhood = EXCLUDED.neighborhood,
    city = EXCLUDED.city,
    state = EXCLUDED.state,
    region = EXCLUDED.region,
    postal_code = EXCLUDED.postal_code,
    latitude = EXCLUDED.latitude,
    longitude = EXCLUDED.longitude,
    geo_precision = EXCLUDED.geo_precision,
    phone = EXCLUDED.phone,
    email = EXCLUDED.email,
    website = EXCLUDED.website,
    whatsapp = EXCLUDED.whatsapp,
    opening_hours = EXCLUDED.opening_hours,
    open_24_hours = EXCLUDED.open_24_hours,
    emergency_care = EXCLUDED.emergency_care,
    wild_animals_care = EXCLUDED.wild_animals_care,
    exotic_animals_care = EXCLUDED.exotic_animals_care,
    surgery_service = EXCLUDED.surgery_service,
    hospitalization_service = EXCLUDED.hospitalization_service,
    specialties = EXCLUDED.specialties,
    services = EXCLUDED.services,
    crmv = EXCLUDED.crmv,
    data_source = EXCLUDED.data_source,
    imported_at = EXCLUDED.imported_at,
    last_updated = EXCLUDED.last_updated,
    verification_status = EXCLUDED.verification_status,
    possible_duplicate = EXCLUDED.possible_duplicate,
    state_origin = EXCLUDED.state_origin,
    incomplete_fields = EXCLUDED.incomplete_fields;

ANALYZE veterinary_establishments;
