#!/usr/bin/env python3
"""
BuscaVet — CLI de Publicação Controlada, Revisão Manual e Rollback da Calibração Geográfica.

Subcomandos:
  - apply-review : Importa decisões de revisão manual (JSON exportado pelo audit_viewer.html).
  - publish      : Promove coordenadas validadas para `latitude_active`/`longitude_active`
                   na base ativa com snapshot pré-publicação e registro de histórico.
  - rollback     : Restaura a base ativa para o snapshot exato pré-publicação (SHA-256 verificado).
  - history      : Exibe o histórico auditável de publicações e rollbacks.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent.parent
if str(Path(__file__).resolve().parent) not in sys.path:
    sys.path.insert(0, str(Path(__file__).resolve().parent))

from geo_calibration.models import GeoStatus
from geo_calibration.publication import (
    apply_manual_reviews,
    load_history,
    publish_calibration,
    rollback_publication,
)


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="BuscaVet — Controle de publicação, revisão manual e rollback de calibração geográfica."
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_rev = sub.add_parser("apply-review", help="Aplica decisões de revisão manual na base de candidatos.")
    p_rev.add_argument(
        "--candidates-csv",
        type=Path,
        default=ROOT_DIR / "data" / "calibration" / "buscavet_estabelecimentos_calibrated_candidates.csv",
    )
    p_rev.add_argument("--decisions", type=Path, required=True, help="JSON de decisões exportado da auditoria.")
    p_rev.add_argument("--reviewer", default="manual_reviewer")

    p_pub = sub.add_parser("publish", help="Publica coordenadas ativas validadas na base nacional.")
    p_pub.add_argument(
        "--candidates-csv",
        type=Path,
        default=ROOT_DIR / "data" / "calibration" / "buscavet_estabelecimentos_calibrated_candidates.csv",
    )
    p_pub.add_argument(
        "--active-csv",
        type=Path,
        default=ROOT_DIR / "data" / "national" / "buscavet_estabelecimentos.csv",
    )
    p_pub.add_argument(
        "--history-dir",
        type=Path,
        default=ROOT_DIR / "data" / "calibration" / "history",
    )
    p_pub.add_argument(
        "--allow-estimated",
        action="store_true",
        help="Além de CONFIRMED_ENTRY, permite publicar registros ESTIMATED_ENTRY dentro do limite de deslocamento.",
    )
    p_pub.add_argument("--max-displacement-m", type=float, default=80.0)
    p_pub.add_argument("--dry-run", action="store_true", help="Simula a publicação sem gravar na base ativa.")
    p_pub.add_argument("--operator", default="buscavet_cli")

    p_rb = sub.add_parser("rollback", help="Restaura a base ativa ao snapshot pré-publicação.")
    p_rb.add_argument(
        "--active-csv",
        type=Path,
        default=ROOT_DIR / "data" / "national" / "buscavet_estabelecimentos.csv",
    )
    p_rb.add_argument(
        "--history-dir",
        type=Path,
        default=ROOT_DIR / "data" / "calibration" / "history",
    )
    p_rb.add_argument("--version", default=None, help="ID da versão a reverter (padrão: última publicação).")
    p_rb.add_argument("--operator", default="buscavet_cli")

    p_hist = sub.add_parser("history", help="Lista o histórico auditável de publicações e rollbacks.")
    p_hist.add_argument(
        "--history-dir",
        type=Path,
        default=ROOT_DIR / "data" / "calibration" / "history",
    )

    return parser.parse_args()


def main() -> int:
    args = parse_args()

    if args.command == "apply-review":
        stats = apply_manual_reviews(
            candidates_csv=args.candidates_csv,
            decisions_json=args.decisions,
            reviewer=args.reviewer,
        )
        print(json.dumps(stats, indent=2, ensure_ascii=False))
        return 0

    if args.command == "publish":
        allowed = [GeoStatus.CONFIRMED_ENTRY.value]
        if args.allow_estimated:
            allowed.append(GeoStatus.ESTIMATED_ENTRY.value)
        res = publish_calibration(
            candidates_csv=args.candidates_csv,
            active_csv=args.active_csv,
            history_dir=args.history_dir,
            allowed_statuses=allowed,
            max_displacement_m=args.max_displacement_m,
            dry_run=args.dry_run,
            operator=args.operator,
        )
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0

    if args.command == "rollback":
        res = rollback_publication(
            active_csv=args.active_csv,
            history_dir=args.history_dir,
            version_id=args.version,
            operator=args.operator,
        )
        print(json.dumps(res, indent=2, ensure_ascii=False))
        return 0

    if args.command == "history":
        entries = load_history(args.history_dir)
        print(json.dumps(entries, indent=2, ensure_ascii=False))
        return 0

    return 1


if __name__ == "__main__":
    raise SystemExit(main())
