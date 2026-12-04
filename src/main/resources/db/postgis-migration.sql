-- =============================================================================
-- BuscaVet — Migração PostgreSQL + PostGIS (Estabelecimentos Veterinários)
-- =============================================================================

CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE IF NOT EXISTS veterinary_establishments (
    id                      BIGSERIAL PRIMARY KEY,
    external_id             VARCHAR(120) UNIQUE,
    name                    VARCHAR(220),
    type                    VARCHAR(30)  NOT NULL,
    address                 VARCHAR(340),
    city                    VARCHAR(120),
    state                   VARCHAR(60),
    latitude                DOUBLE PRECISION NOT NULL,
    longitude               DOUBLE PRECISION NOT NULL,
    phone                   VARCHAR(100),
    whatsapp                VARCHAR(100),
    website                 VARCHAR(300),
    opening_hours           VARCHAR(250),
    open_24_hours           BOOLEAN NOT NULL DEFAULT FALSE,
    emergency_care          BOOLEAN NOT NULL DEFAULT FALSE,
    wild_animals_care       BOOLEAN NOT NULL DEFAULT FALSE,
    exotic_animals_care     BOOLEAN NOT NULL DEFAULT FALSE,
    surgery_service         BOOLEAN NOT NULL DEFAULT FALSE,
    hospitalization_service BOOLEAN NOT NULL DEFAULT FALSE,
    specialties             VARCHAR(500),
    services                VARCHAR(500),
    crmv                    VARCHAR(80),
    data_source             VARCHAR(120) NOT NULL,
    last_updated            TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    location                GEOGRAPHY(POINT, 4326) GENERATED ALWAYS AS (
                                ST_SetSRID(ST_MakePoint(longitude, latitude), 4326)::geography
                            ) STORED
);

CREATE INDEX IF NOT EXISTS idx_vet_est_location_gist
    ON veterinary_establishments USING GIST (location);

CREATE INDEX IF NOT EXISTS idx_vet_est_lat_lng
    ON veterinary_establishments (latitude, longitude);

CREATE INDEX IF NOT EXISTS idx_vet_est_type
    ON veterinary_establishments (type);

CREATE INDEX IF NOT EXISTS idx_vet_est_open24h
    ON veterinary_establishments (open_24_hours);
