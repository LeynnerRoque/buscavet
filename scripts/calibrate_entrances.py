#!/usr/bin/env python3
"""
BuscaVet — CLI de Calibração Geográfica por Entrada Física (Modo Simulação).

Executa de forma segura sem modificar `data/national/buscavet_estabelecimentos.csv`:
  1. Extrai evidências geográficas do OpenStreetMap Brasil (`brazil-latest.osm.pbf`) via PyOsmium
     com cache em DuckDB (`data/calibration/osm_evidence_cache.duckdb`);
  2. Associa estabelecimentos <-> edifícios <-> entradas físicas <-> rede viária com
     regras conservadoras anti-vizinho;
  3. Gera base de coordenadas candidatas (`latitude_original`, `latitude_calibrated`, `latitude_active`),
     base de auditoria, relatórios nacionais/UF/município (CSV, XLSX, JSON, Markdown)
     e visualizador cartográfico interativo com 5 camadas GeoJSON.

Exemplo:
  py scripts/calibrate_entrances.py
  py scripts/calibrate_entrances.py --uf SP RJ --force-extract-osm
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent.parent
if str(Path(__file__).resolve().parent) not in sys.path:
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from geo_calibration.audit_exporter import export_audit_visual_assets
from geo_calibration.calibration_engine import run_full_pipeline
from geo_calibration.models import CalibrationConfig


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="BuscaVet — Calibração Geográfica por Entrada Física (execução em modo simulação)."
    )
    parser.add_argument(
        "--national-csv",
        type=Path,
        default=ROOT_DIR / "data" / "national" / "buscavet_estabelecimentos.csv",
        help="Caminho da base nacional consolidada (somente leitura na simulação).",
    )
    parser.add_argument(
        "--pbf",
        type=Path,
        default=ROOT_DIR / "data" / "raw" / "brazil-latest.osm.pbf",
        help="Caminho do extrato OpenStreetMap Brasil (Geofabrik .osm.pbf).",
    )
    parser.add_argument(
        "--rfb-geocoded",
        type=Path,
        default=ROOT_DIR / "data" / "raw" / "rfb" / "rfb_veterinary_geocoded.csv",
        help="Caminho auxiliar da base RFB geocodificada via CNEFE 2022 (somente leitura).",
    )
    parser.add_argument(
        "--raw-tags",
        type=Path,
        default=ROOT_DIR / "data" / "national" / "buscavet_raw_tags.csv",
        help="Caminho das tags originais do OpenStreetMap (somente leitura).",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=ROOT_DIR / "data" / "calibration",
        help="Diretório de saída da simulação, auditoria e relatórios.",
    )
    parser.add_argument(
        "--location-storage",
        choices=["id_tracker", "sparse_file_array", "flex_mem", "dense_file_array"],
        default="id_tracker",
        help="Estratégia de extração PyOsmium (padrão rápido e de baixa RAM: id_tracker em C++).",
    )
    parser.add_argument(
        "--force-extract-osm",
        action="store_true",
        help="Ignora o cache DuckDB e reextrai as evidências diretamente do .osm.pbf.",
    )
    parser.add_argument(
        "--skip-pbf",
        action="store_true",
        help="Executa apenas sobre os dados cadastrais sem ler o .osm.pbf (útil para diagnóstico rápido).",
    )
    parser.add_argument(
        "--uf",
        nargs="*",
        default=None,
        help="Filtra a simulação para uma ou mais UFs (ex: --uf SP RJ).",
    )
    parser.add_argument(
        "--limit",
        type=int,
        default=None,
        help="Limita a quantidade de estabelecimentos processados (para testes rápidos).",
    )
    parser.add_argument(
        "--search-radius-m",
        type=float,
        default=90.0,
        help="Raio máximo de busca espacial de edifícios e entradas (metros).",
    )
    parser.add_argument(
        "--max-confirmed-displacement-m",
        type=float,
        default=55.0,
        help="Deslocamento máximo permitido para classificação CONFIRMED_ENTRY sem vínculo direto por OSM ID.",
    )
    parser.add_argument(
        "--max-estimated-displacement-m",
        type=float,
        default=85.0,
        help="Deslocamento máximo permitido antes de exigir revisão manual.",
    )
    parser.add_argument(
        "--max-audit-map-features",
        type=int,
        default=2500,
        help="Limite de casos exportados nas camadas GeoJSON e no visualizador HTML.",
    )
    return parser.parse_args()


def main() -> int:
    args = parse_args()

    config = CalibrationConfig(
        search_radius_m=args.search_radius_m,
        max_confirmed_displacement_m=args.max_confirmed_displacement_m,
        max_estimated_displacement_m=args.max_estimated_displacement_m,
    )

    establishments, decisions, summary = run_full_pipeline(
        national_csv=args.national_csv,
        pbf_path=args.pbf,
        output_dir=args.output_dir,
        rfb_geocoded_path=args.rfb_geocoded if args.rfb_geocoded.exists() else None,
        raw_tags_path=args.raw_tags if args.raw_tags.exists() else None,
        config=config,
        force_extract_osm=args.force_extract_osm,
        location_storage=args.location_storage,
        uf_filter=args.uf,
        limit=args.limit,
        skip_pbf=args.skip_pbf,
    )

    visual_assets = export_audit_visual_assets(
        output_dir=args.output_dir,
        establishments=establishments,
        decisions=decisions,
        summary=summary,
        max_features=args.max_audit_map_features,
    )

    print("\n=== BuscaVet — Simulação de Calibração Geográfica Concluída ===")
    print(json.dumps(summary["national"], indent=2, ensure_ascii=False))
    print(f"\nVisualizador de auditoria: {visual_assets['audit_viewer_html']}")
    print(f"Relatório Markdown: {args.output_dir / 'reports' / 'calibration_audit_report.md'}")
    print(f"Base ativa preservada sem alterações: {args.national_csv}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
