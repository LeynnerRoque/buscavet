#!/usr/bin/env python3
"""
BuscaVet — Script de migração futura: CSV nacional (OSM + Receita Federal CNPJ) -> PostgreSQL + PostGIS.

Importa todos os registros de data/national/buscavet_estabelecimentos.csv para PostgreSQL + PostGIS
preservando id, id_interno, osm_id, osm_type, external_id, cnpj, precisao_geografica e demais campos.

Uso:
  pip install psycopg[binary]
  py scripts/migrate_csv_to_postgres.py --dsn "postgresql://buscavet:senha@localhost:5432/buscavet"
"""

from __future__ import annotations

import argparse
import csv
import sys
from pathlib import Path
from typing import Optional


DDL_STATEMENTS = """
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

CREATE INDEX IF NOT EXISTS idx_vet_est_location_gist ON veterinary_establishments USING GIST (location);
CREATE INDEX IF NOT EXISTS idx_vet_est_lat_lng ON veterinary_establishments (latitude, longitude);
CREATE INDEX IF NOT EXISTS idx_vet_est_state_city ON veterinary_establishments (state, city);
CREATE INDEX IF NOT EXISTS idx_vet_est_type_24h ON veterinary_establishments (type, open_24_hours);
CREATE INDEX IF NOT EXISTS idx_vet_est_osm ON veterinary_establishments (osm_type, osm_id) WHERE osm_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_vet_est_cnpj ON veterinary_establishments (cnpj) WHERE cnpj IS NOT NULL;
"""

UPSERT_SQL = """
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
) VALUES (
    %(id)s, %(internal_id)s, %(osm_id)s, %(osm_type)s, %(external_id)s, %(cnpj)s,
    %(name)s, %(type)s, %(type_label)s, %(address)s, %(neighborhood)s, %(city)s, %(state)s, %(region)s, %(postal_code)s,
    %(latitude)s, %(longitude)s, %(geo_precision)s,
    %(phone)s, %(email)s, %(website)s, %(whatsapp)s, %(opening_hours)s,
    %(open_24_hours)s, %(emergency_care)s, %(wild_animals_care)s, %(exotic_animals_care)s,
    %(surgery_service)s, %(hospitalization_service)s,
    %(specialties)s, %(services)s, %(crmv)s,
    %(data_source)s, %(imported_at)s, %(last_updated)s,
    %(verification_status)s, %(possible_duplicate)s, %(state_origin)s, %(incomplete_fields)s
)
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
    incomplete_fields = EXCLUDED.incomplete_fields
"""


def opt_str(val: Optional[str]) -> Optional[str]:
    if val is None:
        return None
    stripped = val.strip()
    return stripped if stripped else None


def opt_int(val: Optional[str]) -> Optional[int]:
    s = opt_str(val)
    return int(s) if s is not None else None


def parse_bool(val: Optional[str]) -> bool:
    return (val or "").strip().lower() == "true"


def row_to_params(row: dict) -> dict:
    return {
        "id": int(row["id"]),
        "internal_id": row["id_interno"].strip(),
        "osm_id": opt_int(row.get("osm_id")),
        "osm_type": opt_str(row.get("osm_type")),
        "external_id": row["external_id"].strip(),
        "cnpj": opt_str(row.get("cnpj")),
        "name": opt_str(row.get("nome")),
        "type": row["tipo"].strip(),
        "type_label": opt_str(row.get("tipo_descricao")),
        "address": opt_str(row.get("endereco")),
        "neighborhood": opt_str(row.get("bairro")),
        "city": opt_str(row.get("municipio")),
        "state": opt_str(row.get("uf")),
        "region": opt_str(row.get("regiao")),
        "postal_code": opt_str(row.get("cep")),
        "latitude": float(row["latitude"]),
        "longitude": float(row["longitude"]),
        "geo_precision": opt_str(row.get("precisao_geografica")),
        "phone": opt_str(row.get("telefone")),
        "email": opt_str(row.get("email")),
        "website": opt_str(row.get("website")),
        "whatsapp": opt_str(row.get("whatsapp")),
        "opening_hours": opt_str(row.get("horarios")),
        "open_24_hours": parse_bool(row.get("funcionamento_24h")),
        "emergency_care": parse_bool(row.get("atendimento_emergencia")),
        "wild_animals_care": parse_bool(row.get("animais_silvestres")),
        "exotic_animals_care": parse_bool(row.get("animais_exoticos")),
        "surgery_service": parse_bool(row.get("cirurgias")),
        "hospitalization_service": parse_bool(row.get("internacao")),
        "specialties": opt_str(row.get("especialidades")),
        "services": opt_str(row.get("servicos")),
        "crmv": opt_str(row.get("crmv")),
        "data_source": row["fonte"].strip(),
        "imported_at": row["data_importacao"].strip(),
        "last_updated": opt_str(row.get("data_atualizacao")) or row["data_importacao"].strip(),
        "verification_status": opt_str(row.get("status_verificacao")),
        "possible_duplicate": opt_str(row.get("possivel_duplicidade")),
        "state_origin": opt_str(row.get("uf_origem")),
        "incomplete_fields": opt_str(row.get("campos_incompletos")),
    }


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Migra buscavet_estabelecimentos.csv para PostgreSQL + PostGIS.")
    parser.add_argument(
        "--csv",
        type=Path,
        default=repo_root / "data" / "national" / "buscavet_estabelecimentos.csv",
        help="Caminho para o CSV nacional",
    )
    parser.add_argument(
        "--dsn",
        required=True,
        help="String de conexão PostgreSQL (ex.: postgresql://buscavet:senha@localhost:5432/buscavet)",
    )
    parser.add_argument("--batch-size", type=int, default=1000, help="Tamanho do lote de inserção")
    parser.add_argument("--dry-run", action="store_true", help="Valida e converte o CSV sem gravar no banco")
    args = parser.parse_args()

    if not args.csv.exists():
        print(f"Erro: arquivo CSV não encontrado em {args.csv}", file=sys.stderr)
        return 1

    with args.csv.open("r", encoding="utf-8", newline="") as fh:
        rows = [row_to_params(r) for r in csv.DictReader(fh)]

    print(f"[BuscaVet] Registros lidos e validados do CSV: {len(rows):,}")
    if args.dry_run:
        print("[BuscaVet] Dry-run concluído com sucesso.")
        return 0

    try:
        import psycopg  # type: ignore
    except ImportError:
        print("Erro: instale psycopg[binary] (`pip install psycopg[binary]`) para executar a migração.", file=sys.stderr)
        return 2

    with psycopg.connect(args.dsn) as conn:
        with conn.cursor() as cur:
            cur.execute(DDL_STATEMENTS)
            for idx in range(0, len(rows), args.batch_size):
                batch = rows[idx : idx + args.batch_size]
                cur.executemany(UPSERT_SQL, batch)
            cur.execute("ANALYZE veterinary_establishments;")
        conn.commit()

    print(f"[BuscaVet] Migração concluída: {len(rows):,} estabelecimentos sincronizados no PostgreSQL + PostGIS.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
