"""Orquestrador da calibração geográfica em modo simulação e gerador de relatórios."""

from __future__ import annotations

import csv
import datetime as dt
import json
import logging
import statistics
import time
from collections import Counter, defaultdict
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

import openpyxl
from openpyxl.styles import Alignment, Font, PatternFill

from .models import (
    CalibrationConfig,
    CalibrationDecision,
    EstablishmentRecord,
    GeoStatus,
    is_valid_brazil_coord,
)
from .osm_evidence_extractor import (
    OsmEvidenceStore,
    extract_osm_evidence_from_pbf,
    load_evidence_cache_duckdb,
    save_evidence_cache_duckdb,
)
from .spatial_matcher import SpatialEvidenceIndex, calibrate_establishment


CALIBRATION_COLUMNS: List[str] = [
    "latitude_original",
    "longitude_original",
    "latitude_calibrated",
    "longitude_calibrated",
    "latitude_active",
    "longitude_active",
    "geo_status",
    "geo_confidence",
    "geo_precision_level",
    "geo_source",
    "calibration_method",
    "entry_type",
    "entry_verified",
    "distance_from_original_meters",
    "calibrated_at",
]

AUDIT_CSV_COLUMNS: List[str] = [
    "id",
    "id_interno",
    "nome",
    "uf",
    "municipio",
    "endereco",
    "cep",
    "precisao_original",
    "latitude_original",
    "longitude_original",
    "latitude_calibrated",
    "longitude_calibrated",
    "latitude_active",
    "longitude_active",
    "distance_from_original_meters",
    "geo_status",
    "geo_confidence",
    "geo_precision_level",
    "geo_source",
    "calibration_method",
    "entry_type",
    "entry_verified",
    "evidence_tier",
    "selected_entrance_osm_id",
    "associated_building_osm_id",
    "associated_building_osm_type",
    "road_connected",
    "road_connection_type",
    "nearest_road_name",
    "nearest_road_distance_m",
    "candidate_count",
    "rejected_candidate_count",
    "decision_reason",
    "candidates_json",
    "calibrated_at",
]


def load_national_establishments(
    csv_path: Path,
    rfb_geocoded_path: Optional[Path] = None,
    raw_tags_path: Optional[Path] = None,
    uf_filter: Optional[Sequence[str]] = None,
    limit: Optional[int] = None,
) -> Tuple[List[str], List[EstablishmentRecord]]:
    """Carrega a base nacional preservando integralmente todas as linhas e colunas originais."""
    uf_set = {u.strip().upper() for u in uf_filter if u.strip()} if uf_filter else None

    # 1) Índice auxiliar de tags originais OSM (somente leitura)
    osm_tags_by_internal: Dict[str, Dict[str, str]] = defaultdict(dict)
    if raw_tags_path is not None and raw_tags_path.exists():
        with raw_tags_path.open("r", encoding="utf-8-sig", newline="") as f:
            reader = csv.DictReader(f)
            for row in reader:
                iid = (row.get("id_interno") or "").strip()
                k = (row.get("tag_key") or "").strip()
                v = (row.get("tag_value") or "").strip()
                if iid and k:
                    osm_tags_by_internal[iid][k] = v

    # 2) Índice auxiliar RFB/CNEFE (somente leitura — nunca altera registros originais do CNPJ)
    rfb_by_cnpj: Dict[str, Dict[str, str]] = {}
    if rfb_geocoded_path is not None and rfb_geocoded_path.exists():
        with rfb_geocoded_path.open("r", encoding="utf-8-sig", newline="") as f:
            reader = csv.DictReader(f)
            for row in reader:
                cnpj = (row.get("cnpj") or "").strip()
                if not cnpj:
                    continue
                if uf_set and (row.get("uf") or "").strip().upper() not in uf_set:
                    continue
                rfb_by_cnpj[cnpj] = {
                    "logradouro": (row.get("logradouro_completo") or "").strip(),
                    "numero": (row.get("numero") or "").strip(),
                    "precisao": (row.get("precisao") or "").strip(),
                    "tipo_resultado": (row.get("tipo_resultado") or "").strip(),
                    "desvio_metros": (row.get("desvio_metros") or "").strip(),
                }

    # 3) Leitura principal de buscavet_estabelecimentos.csv
    records: List[EstablishmentRecord] = []
    with csv_path.open("r", encoding="utf-8-sig", newline="") as f:
        reader = csv.DictReader(f)
        fieldnames = list(reader.fieldnames or [])
        for row in reader:
            uf = (row.get("uf") or "").strip().upper()
            if uf_set and uf not in uf_set:
                continue

            # Preserva latitude_original/longitude_original se já existirem no CSV
            raw_lat = row.get("latitude_original") or row.get("latitude") or ""
            raw_lon = row.get("longitude_original") or row.get("longitude") or ""
            try:
                lat_orig = float(raw_lat)
                lon_orig = float(raw_lon)
            except (TypeError, ValueError):
                continue

            osm_id_raw = (row.get("osm_id") or "").strip()
            osm_id = int(osm_id_raw) if osm_id_raw.isdigit() else None
            cnpj = (row.get("cnpj") or "").strip()
            id_interno = (row.get("id_interno") or "").strip()
            rfb_info = rfb_by_cnpj.get(cnpj, {})

            desvio_val: Optional[float] = None
            if rfb_info.get("desvio_metros"):
                try:
                    desvio_val = float(rfb_info["desvio_metros"])
                except ValueError:
                    desvio_val = None

            records.append(
                EstablishmentRecord(
                    id=(row.get("id") or "").strip(),
                    id_interno=id_interno,
                    osm_id=osm_id,
                    osm_type=(row.get("osm_type") or "").strip().lower(),
                    external_id=(row.get("external_id") or "").strip(),
                    cnpj=cnpj,
                    nome=(row.get("nome") or "").strip(),
                    tipo=(row.get("tipo") or "").strip(),
                    endereco=(row.get("endereco") or "").strip(),
                    bairro=(row.get("bairro") or "").strip(),
                    municipio=(row.get("municipio") or "").strip(),
                    uf=uf or "N/I",
                    regiao=(row.get("regiao") or "").strip(),
                    cep=(row.get("cep") or "").strip(),
                    latitude_original=lat_orig,
                    longitude_original=lon_orig,
                    precisao_geografica=(row.get("precisao_geografica") or "").strip(),
                    fonte=(row.get("fonte") or "").strip(),
                    status_verificacao=(row.get("status_verificacao") or "").strip(),
                    logradouro=rfb_info.get("logradouro", ""),
                    numero=rfb_info.get("numero", ""),
                    cnefe_precisao=rfb_info.get("precisao", ""),
                    cnefe_tipo_resultado=rfb_info.get("tipo_resultado", ""),
                    cnefe_desvio_metros=desvio_val,
                    osm_tags=dict(osm_tags_by_internal.get(id_interno, {})),
                    raw_row=dict(row),
                )
            )
            if limit is not None and len(records) >= limit:
                break

    return fieldnames, records


def run_calibration_simulation(
    establishments: Sequence[EstablishmentRecord],
    evidence_store: OsmEvidenceStore,
    config: CalibrationConfig,
    calibrated_at: Optional[str] = None,
) -> List[CalibrationDecision]:
    """Executa a calibração geográfica em modo simulação para todos os estabelecimentos."""
    ts = calibrated_at or dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    index = SpatialEvidenceIndex(evidence_store)
    decisions: List[CalibrationDecision] = []
    for est in establishments:
        decisions.append(calibrate_establishment(est, index, config, calibrated_at=ts))
    return decisions


def write_candidates_csv(
    output_path: Path,
    original_fieldnames: Sequence[str],
    establishments: Sequence[EstablishmentRecord],
    decisions: Sequence[CalibrationDecision],
) -> None:
    """Grava a base completa de candidatos preservando 100% dos campos originais e sem alterar a base ativa."""
    output_path.parent.mkdir(parents=True, exist_ok=True)
    header = list(original_fieldnames)
    for col in CALIBRATION_COLUMNS:
        if col not in header:
            header.append(col)

    with output_path.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=header)
        writer.writeheader()
        for est, dec in zip(establishments, decisions):
            out = dict(est.raw_row)
            # Garante preservação absoluta das coordenadas originais e ativa inalterada em simulação
            out["latitude"] = f"{dec.latitude_active:.7f}"
            out["longitude"] = f"{dec.longitude_active:.7f}"
            out["latitude_original"] = f"{dec.latitude_original:.7f}"
            out["longitude_original"] = f"{dec.longitude_original:.7f}"
            out["latitude_calibrated"] = f"{dec.latitude_calibrated:.7f}" if dec.latitude_calibrated is not None else ""
            out["longitude_calibrated"] = f"{dec.longitude_calibrated:.7f}" if dec.longitude_calibrated is not None else ""
            out["latitude_active"] = f"{dec.latitude_active:.7f}"
            out["longitude_active"] = f"{dec.longitude_active:.7f}"
            out["geo_status"] = dec.geo_status.value
            out["geo_confidence"] = f"{dec.geo_confidence:.4f}"
            out["geo_precision_level"] = dec.geo_precision_level.value
            out["geo_source"] = dec.geo_source
            out["calibration_method"] = dec.calibration_method
            out["entry_type"] = dec.entry_type.value
            out["entry_verified"] = "true" if dec.entry_verified else "false"
            out["distance_from_original_meters"] = f"{dec.distance_from_original_meters:.2f}"
            out["calibrated_at"] = dec.calibrated_at
            writer.writerow(out)


_FORMULA_PREFIXES = ("=", "+", "-", "@", "\t", "\r")


def neutralize_spreadsheet_formula(value: object) -> object:
    """Neutraliza potencial CSV/Excel Formula Injection em células textuais sem alterar valores numéricos."""
    if not isinstance(value, str) or not value:
        return value
    stripped = value.lstrip(" ")
    if stripped and stripped[0] in _FORMULA_PREFIXES:
        try:
            float(stripped)
            return value
        except ValueError:
            return "'" + value
    return value


def write_audit_base_csv(
    output_path: Path,
    establishments: Sequence[EstablishmentRecord],
    decisions: Sequence[CalibrationDecision],
    include_unchanged: bool = False,
) -> int:
    """Grava a base de auditoria comparando original, candidata, edifício, fonte e motivo."""
    output_path.parent.mkdir(parents=True, exist_ok=True)
    written = 0
    with output_path.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=AUDIT_CSV_COLUMNS)
        writer.writeheader()
        for est, dec in zip(establishments, decisions):
            has_audit_event = (
                dec.geo_status in {GeoStatus.CONFIRMED_ENTRY, GeoStatus.ESTIMATED_ENTRY, GeoStatus.MANUAL_REVIEW}
                or dec.candidate_count > 0
                or dec.rejected_candidate_count > 0
            )
            if not include_unchanged and not has_audit_event:
                continue
            writer.writerow(
                {
                    "id": dec.establishment_id,
                    "id_interno": neutralize_spreadsheet_formula(dec.id_interno),
                    "nome": neutralize_spreadsheet_formula(dec.nome),
                    "uf": neutralize_spreadsheet_formula(dec.uf),
                    "municipio": neutralize_spreadsheet_formula(dec.municipio),
                    "endereco": neutralize_spreadsheet_formula(est.endereco),
                    "cep": neutralize_spreadsheet_formula(est.cep),
                    "precisao_original": neutralize_spreadsheet_formula(est.precisao_geografica),
                    "latitude_original": f"{dec.latitude_original:.7f}",
                    "longitude_original": f"{dec.longitude_original:.7f}",
                    "latitude_calibrated": f"{dec.latitude_calibrated:.7f}" if dec.latitude_calibrated is not None else "",
                    "longitude_calibrated": f"{dec.longitude_calibrated:.7f}" if dec.longitude_calibrated is not None else "",
                    "latitude_active": f"{dec.latitude_active:.7f}",
                    "longitude_active": f"{dec.longitude_active:.7f}",
                    "distance_from_original_meters": f"{dec.distance_from_original_meters:.2f}",
                    "geo_status": dec.geo_status.value,
                    "geo_confidence": f"{dec.geo_confidence:.4f}",
                    "geo_precision_level": dec.geo_precision_level.value,
                    "geo_source": neutralize_spreadsheet_formula(dec.geo_source),
                    "calibration_method": neutralize_spreadsheet_formula(dec.calibration_method),
                    "entry_type": dec.entry_type.value,
                    "entry_verified": "true" if dec.entry_verified else "false",
                    "evidence_tier": dec.evidence_tier,
                    "selected_entrance_osm_id": dec.selected_entrance_osm_id if dec.selected_entrance_osm_id is not None else "",
                    "associated_building_osm_id": dec.associated_building_osm_id if dec.associated_building_osm_id is not None else "",
                    "associated_building_osm_type": dec.associated_building_osm_type,
                    "road_connected": "true" if dec.road_connected else "false",
                    "road_connection_type": dec.road_connection_type,
                    "nearest_road_name": neutralize_spreadsheet_formula(dec.nearest_road_name),
                    "nearest_road_distance_m": f"{dec.nearest_road_distance_m:.2f}" if dec.nearest_road_distance_m is not None else "",
                    "candidate_count": dec.candidate_count,
                    "rejected_candidate_count": dec.rejected_candidate_count,
                    "decision_reason": neutralize_spreadsheet_formula(dec.decision_reason),
                    "candidates_json": neutralize_spreadsheet_formula(json.dumps([c.to_audit_dict() for c in dec.candidates], ensure_ascii=False)),
                    "calibrated_at": dec.calibrated_at,
                }
            )
            written += 1
    return written


def _compute_group_metrics(
    decisions: Sequence[CalibrationDecision],
    thresholds_m: Sequence[float],
) -> Dict[str, object]:
    total = len(decisions)
    status_counts = Counter(d.geo_status.value for d in decisions)
    source_counts = Counter(d.geo_source for d in decisions)
    entry_type_counts = Counter(d.entry_type.value for d in decisions)
    precision_counts = Counter(d.geo_precision_level.value for d in decisions)

    # Deslocamentos considerados apenas para registros com coordenada candidata calculada
    displaced = [
        d.distance_from_original_meters
        for d in decisions
        if d.latitude_calibrated is not None and d.longitude_calibrated is not None
    ]
    mean_disp = round(statistics.fmean(displaced), 2) if displaced else 0.0
    median_disp = round(statistics.median(displaced), 2) if displaced else 0.0
    max_disp = round(max(displaced), 2) if displaced else 0.0

    above_thresholds = {
        f"above_{int(t)}m": sum(1 for dist in displaced if dist > t)
        for t in thresholds_m
    }

    return {
        "total_establishments": total,
        "confirmed_entry": status_counts.get(GeoStatus.CONFIRMED_ENTRY.value, 0),
        "estimated_entry": status_counts.get(GeoStatus.ESTIMATED_ENTRY.value, 0),
        "address_location": status_counts.get(GeoStatus.ADDRESS_LOCATION.value, 0),
        "original_location": status_counts.get(GeoStatus.ORIGINAL_LOCATION.value, 0),
        "manual_review": status_counts.get(GeoStatus.MANUAL_REVIEW.value, 0),
        "candidates_with_calibrated_coord": len(displaced),
        "road_connected_candidates": sum(1 for d in decisions if d.road_connected),
        "rejected_neighbor_candidates_total": sum(d.rejected_candidate_count for d in decisions),
        "mean_displacement_meters": mean_disp,
        "median_displacement_meters": median_disp,
        "max_displacement_meters": max_disp,
        "displacements_above_thresholds": above_thresholds,
        "by_source": dict(sorted(source_counts.items())),
        "by_entry_type": dict(sorted(entry_type_counts.items())),
        "by_precision_level": dict(sorted(precision_counts.items())),
    }


def generate_reports(
    reports_dir: Path,
    establishments: Sequence[EstablishmentRecord],
    decisions: Sequence[CalibrationDecision],
    evidence_stats: Dict[str, object],
    config: CalibrationConfig,
    simulation_mode: bool = True,
) -> Dict[str, object]:
    """Gera relatórios estatísticos nacionais, por UF e por município (JSON, CSV, XLSX e Markdown)."""
    reports_dir.mkdir(parents=True, exist_ok=True)
    thresholds = config.report_displacement_thresholds_m

    national = _compute_group_metrics(decisions, thresholds)

    # Agrupamento por UF
    by_uf_groups: Dict[str, List[CalibrationDecision]] = defaultdict(list)
    by_mun_groups: Dict[Tuple[str, str], List[CalibrationDecision]] = defaultdict(list)
    for d in decisions:
        by_uf_groups[d.uf or "N/I"].append(d)
        by_mun_groups[(d.uf or "N/I", d.municipio or "N/I")].append(d)

    uf_rows: List[Dict[str, object]] = []
    for uf in sorted(by_uf_groups.keys()):
        m = _compute_group_metrics(by_uf_groups[uf], thresholds)
        row: Dict[str, object] = {
            "uf": uf,
            "total_estabelecimentos": m["total_establishments"],
            "entradas_confirmadas": m["confirmed_entry"],
            "entradas_estimadas": m["estimated_entry"],
            "enderecos_sem_entrada": m["address_location"],
            "originais_mantidas": m["original_location"],
            "revisao_manual": m["manual_review"],
            "candidatos_conectados_via": m["road_connected_candidates"],
            "candidatos_vizinhos_rejeitados": m["rejected_neighbor_candidates_total"],
            "distancia_media_m": m["mean_displacement_meters"],
            "distancia_mediana_m": m["median_displacement_meters"],
            "distancia_maxima_m": m["max_displacement_meters"],
        }
        for t in thresholds:
            row[f"deslocados_acima_{int(t)}m"] = m["displacements_above_thresholds"][f"above_{int(t)}m"]
        row["distribuicao_fontes"] = json.dumps(m["by_source"], ensure_ascii=False)
        uf_rows.append(row)

    uf_csv_path = reports_dir / "calibration_by_uf.csv"
    if uf_rows:
        with uf_csv_path.open("w", encoding="utf-8", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(uf_rows[0].keys()))
            writer.writeheader()
            writer.writerows(uf_rows)

    # Agrupamento por Município
    mun_rows: List[Dict[str, object]] = []
    for uf, mun in sorted(by_mun_groups.keys()):
        m = _compute_group_metrics(by_mun_groups[(uf, mun)], thresholds)
        row = {
            "uf": uf,
            "municipio": mun,
            "total_estabelecimentos": m["total_establishments"],
            "entradas_confirmadas": m["confirmed_entry"],
            "entradas_estimadas": m["estimated_entry"],
            "enderecos_sem_entrada": m["address_location"],
            "originais_mantidas": m["original_location"],
            "revisao_manual": m["manual_review"],
            "distancia_media_m": m["mean_displacement_meters"],
            "distancia_mediana_m": m["median_displacement_meters"],
        }
        for t in thresholds:
            row[f"deslocados_acima_{int(t)}m"] = m["displacements_above_thresholds"][f"above_{int(t)}m"]
        mun_rows.append(row)

    mun_csv_path = reports_dir / "calibration_by_municipality.csv"
    if mun_rows:
        with mun_csv_path.open("w", encoding="utf-8", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(mun_rows[0].keys()))
            writer.writeheader()
            writer.writerows(mun_rows)

    # JSON consolidado
    summary: Dict[str, object] = {
        "generated_at_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "simulation_mode": simulation_mode,
        "active_base_modified": False if simulation_mode else True,
        "methodology_note": (
            "Os estados refletem exclusivamente o nível de evidência cartográfica e cadastral "
            "disponível (OSM ODbL 1.0 + RFB CNPJ + IBGE CNEFE 2022). Nenhuma taxa de precisão "
            "geográfica de campo é declarada sem validação de campo ou referência independente."
        ),
        "license_attribution": (
            "OpenStreetMap © contribuidores do OpenStreetMap (ODbL 1.0); "
            "Dados Abertos CNPJ — Receita Federal do Brasil; IBGE CNEFE 2022."
        ),
        "config": {
            "search_radius_m": config.search_radius_m,
            "max_confirmed_displacement_m": config.max_confirmed_displacement_m,
            "max_estimated_displacement_m": config.max_estimated_displacement_m,
            "road_proximity_threshold_m": config.road_proximity_threshold_m,
            "confirmed_min_confidence": config.confirmed_min_confidence,
            "estimated_min_confidence": config.estimated_min_confidence,
            "report_displacement_thresholds_m": list(config.report_displacement_thresholds_m),
        },
        "osm_evidence_extraction": evidence_stats,
        "national": national,
        "uf_count": len(uf_rows),
        "municipality_count": len(mun_rows),
    }

    summary_json_path = reports_dir / "calibration_summary.json"
    summary_json_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    # Relatório Markdown auditável
    _write_markdown_report(reports_dir / "calibration_audit_report.md", summary, uf_rows, decisions)

    # Planilha Excel multi-abas
    _write_excel_report(reports_dir / "calibration_reports.xlsx", summary, uf_rows, mun_rows, decisions)

    return summary


def _write_markdown_report(
    md_path: Path,
    summary: Dict[str, object],
    uf_rows: Sequence[Dict[str, object]],
    decisions: Sequence[CalibrationDecision],
) -> None:
    nat: Dict[str, object] = summary["national"]  # type: ignore[assignment]
    osm_s: Dict[str, object] = summary["osm_evidence_extraction"]  # type: ignore[assignment]
    above: Dict[str, int] = nat["displacements_above_thresholds"]  # type: ignore[assignment]
    by_src: Dict[str, int] = nat["by_source"]  # type: ignore[assignment]
    by_ent: Dict[str, int] = nat["by_entry_type"]  # type: ignore[assignment]

    lines: List[str] = [
        "# BuscaVet — Relatório de Auditoria Inicial de Calibração Geográfica por Entrada Física",
        "",
        f"- **Data de geração (UTC):** `{summary['generated_at_utc']}`",
        f"- **Modo de execução:** `{'SIMULAÇÃO (base ativa preservada intacta)' if summary['simulation_mode'] else 'PUBLICADO'}`",
        f"- **Total de estabelecimentos avaliados:** **{nat['total_establishments']:,}**".replace(",", "."),
        f"- **UFs avaliadas:** `{summary['uf_count']}` | **Municípios:** `{summary['municipality_count']:,}`".replace(",", "."),
        "",
        "> **Nota metodológica:** Os indicadores abaixo representam estritamente o volume de evidências cartográficas e cadastrais identificadas na base (OSM + RFB + IBGE CNEFE 2022). **Nenhuma taxa de precisão geográfica de campo é declarada** sem validação presencial ou referência independente.",
        "",
        "## 1. Resumo Nacional por Classificação (`geo_status`)",
        "",
        "| Classificação (`geo_status`) | Quantidade | Percentual | Significado |",
        "| :--- | ---: | ---: | :--- |",
    ]
    total = max(1, int(nat["total_establishments"]))
    status_desc = [
        ("CONFIRMED_ENTRY", int(nat["confirmed_entry"]), "Entrada física identificada e associada com alta confiança"),
        ("ESTIMATED_ENTRY", int(nat["estimated_entry"]), "Entrada candidata estimada com evidências consistentes"),
        ("ADDRESS_LOCATION", int(nat["address_location"]), "Endereço individual identificado (CNEFE/OSM), entrada não confirmada"),
        ("ORIGINAL_LOCATION", int(nat["original_location"]), "Coordenada original mantida sem evidência superior"),
        ("MANUAL_REVIEW", int(nat["manual_review"]), "Ambiguidade, multi-inquilino ou deslocamento acima do limite seguro"),
    ]
    for st, qty, desc in status_desc:
        pct = 100.0 * qty / total
        qty_fmt = f"{qty:,}".replace(",", ".")
        lines.append(f"| `{st}` | {qty_fmt} | {pct:.2f}% | {desc} |")

    lines.extend([
        "",
        "## 2. Evidências OSM Extraídas na Região de Interesse (ROI)",
        "",
        f"- **Entradas/Acessos extraídos (`entrance=*` / `barrier=*`):** {osm_s.get('extracted_entrances', 0)}",
        f"- **Edifícios extraídos (`building=*` ways + relations):** {osm_s.get('extracted_buildings', 0)}",
        f"- **Trechos de rede viária (`highway=*`):** {osm_s.get('extracted_roads', 0)}",
        f"- **Candidatos vizinhos/conflitantes rejeitados automaticamente:** {nat['rejected_neighbor_candidates_total']}",
        f"- **Candidatos com conectividade viária verificada:** {nat['road_connected_candidates']}",
        "",
        "## 3. Estatísticas de Deslocamento (Candidatos com Entrada Identificada)",
        "",
        f"- **Total com coordenada candidata:** {nat['candidates_with_calibrated_coord']}",
        f"- **Distância média de deslocamento:** `{nat['mean_displacement_meters']:.2f} m`",
        f"- **Distância mediana de deslocamento:** `{nat['median_displacement_meters']:.2f} m`",
        f"- **Distância máxima observada:** `{nat['max_displacement_meters']:.2f} m`",
    ])
    for k, v in above.items():
        lines.append(f"- **Deslocados `{k}`:** {v}")

    lines.extend([
        "",
        "## 4. Distribuição por Fonte (`geo_source`)",
        "",
        "| Fonte (`geo_source`) | Quantidade |",
        "| :--- | ---: |",
    ])
    for src, qty in sorted(by_src.items(), key=lambda kv: -kv[1]):
        lines.append(f"| `{src}` | {qty:,} |".replace(",", "."))

    lines.extend([
        "",
        "## 5. Distribuição por Tipo de Entrada (`entry_type`)",
        "",
        "| Tipo de Entrada (`entry_type`) | Quantidade |",
        "| :--- | ---: |",
    ])
    for et, qty in sorted(by_ent.items(), key=lambda kv: -kv[1]):
        lines.append(f"| `{et}` | {qty:,} |".replace(",", "."))

    lines.extend([
        "",
        "## 6. Resumo por Unidade Federativa (UF)",
        "",
        "| UF | Total | Confirmadas | Estimadas | Endereço | Originais | Revisão Manual | Média (m) | Mediana (m) |",
        "| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |",
    ])
    for r in uf_rows:
        lines.append(
            f"| `{r['uf']}` | {r['total_estabelecimentos']} | {r['entradas_confirmadas']} | "
            f"{r['entradas_estimadas']} | {r['enderecos_sem_entrada']} | {r['originais_mantidas']} | "
            f"{r['revisao_manual']} | {r['distancia_media_m']} | {r['distancia_mediana_m']} |"
        )

    # Amostra de casos calibrados para inspeção rápida
    sample_cases = [
        d for d in decisions
        if d.geo_status in {GeoStatus.CONFIRMED_ENTRY, GeoStatus.ESTIMATED_ENTRY, GeoStatus.MANUAL_REVIEW}
    ][:15]
    if sample_cases:
        lines.extend([
            "",
            "## 7. Amostra de Casos Candidatos / Revisão Manual",
            "",
            "| ID Interno | Nome | UF | Status | Tipo Entrada | Confiança | Deslocamento (m) | Método |",
            "| :--- | :--- | :--- | :--- | :--- | ---: | ---: | :--- |",
        ])
        for d in sample_cases:
            safe_name = d.nome.replace("|", "/")[:45]
            lines.append(
                f"| `{d.id_interno}` | {safe_name} | `{d.uf}` | `{d.geo_status.value}` | "
                f"`{d.entry_type.value}` | {d.geo_confidence:.2f} | {d.distance_from_original_meters:.1f} | `{d.calibration_method}` |"
            )

    lines.extend([
        "",
        "## 8. Licenças e Atribuição",
        "",
        f"- {summary['license_attribution']}",
    ])

    md_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def _write_excel_report(
    xlsx_path: Path,
    summary: Dict[str, object],
    uf_rows: Sequence[Dict[str, object]],
    mun_rows: Sequence[Dict[str, object]],
    decisions: Sequence[CalibrationDecision],
) -> None:
    wb = openpyxl.Workbook()
    header_fill = PatternFill(start_color="1D7B62", end_color="1D7B62", fill_type="solid")
    header_font = Font(bold=True, color="FFFFFF")

    def style_header(ws) -> None:
        for cell in ws[1]:
            cell.fill = header_fill
            cell.font = header_font
            cell.alignment = Alignment(horizontal="center")

    # Aba 1: Resumo Nacional
    ws_sum = wb.active
    ws_sum.title = "Resumo Nacional"
    ws_sum.append(["Métrica", "Valor"])
    style_header(ws_sum)
    nat: Dict[str, object] = summary["national"]  # type: ignore[assignment]
    for k in [
        "total_establishments",
        "confirmed_entry",
        "estimated_entry",
        "address_location",
        "original_location",
        "manual_review",
        "candidates_with_calibrated_coord",
        "road_connected_candidates",
        "rejected_neighbor_candidates_total",
        "mean_displacement_meters",
        "median_displacement_meters",
        "max_displacement_meters",
    ]:
        ws_sum.append([k, nat[k]])
    ws_sum.append(["simulation_mode", str(summary["simulation_mode"])])
    ws_sum.append(["generated_at_utc", str(summary["generated_at_utc"])])
    ws_sum.append(["methodology_note", str(summary["methodology_note"])])

    def safe_row(values: Sequence[object]) -> List[object]:
        return [neutralize_spreadsheet_formula(v) for v in values]

    # Aba 2: Por UF
    ws_uf = wb.create_sheet("Por UF")
    if uf_rows:
        headers = list(uf_rows[0].keys())
        ws_uf.append(headers)
        style_header(ws_uf)
        for r in uf_rows:
            ws_uf.append(safe_row([r[h] for h in headers]))

    # Aba 3: Por Município (top 2000 por total)
    ws_mun = wb.create_sheet("Por Município")
    if mun_rows:
        headers = list(mun_rows[0].keys())
        ws_mun.append(headers)
        style_header(ws_mun)
        sorted_mun = sorted(mun_rows, key=lambda r: (-int(r["total_estabelecimentos"]), str(r["uf"]), str(r["municipio"])))
        for r in sorted_mun:
            ws_mun.append(safe_row([r[h] for h in headers]))

    # Aba 4: Candidatos Calibrados
    ws_cal = wb.create_sheet("Candidatos Calibrados")
    cal_headers = [
        "id_interno", "nome", "uf", "municipio", "geo_status", "geo_confidence",
        "entry_type", "entry_verified", "distance_from_original_meters", "geo_source",
        "calibration_method", "road_connected", "nearest_road_name", "decision_reason",
    ]
    ws_cal.append(cal_headers)
    style_header(ws_cal)
    for d in decisions:
        if d.geo_status in {GeoStatus.CONFIRMED_ENTRY, GeoStatus.ESTIMATED_ENTRY}:
            ws_cal.append(safe_row([
                d.id_interno, d.nome, d.uf, d.municipio, d.geo_status.value, d.geo_confidence,
                d.entry_type.value, d.entry_verified, d.distance_from_original_meters, d.geo_source,
                d.calibration_method, d.road_connected, d.nearest_road_name, d.decision_reason,
            ]))

    # Aba 5: Revisão Manual
    ws_rev = wb.create_sheet("Revisão Manual")
    ws_rev.append(cal_headers)
    style_header(ws_rev)
    for d in decisions:
        if d.geo_status == GeoStatus.MANUAL_REVIEW:
            ws_rev.append(safe_row([
                d.id_interno, d.nome, d.uf, d.municipio, d.geo_status.value, d.geo_confidence,
                d.entry_type.value, d.entry_verified, d.distance_from_original_meters, d.geo_source,
                d.calibration_method, d.road_connected, d.nearest_road_name, d.decision_reason,
            ]))

    wb.save(xlsx_path)


def setup_calibration_logger(log_path: Path) -> logging.Logger:
    log_path.parent.mkdir(parents=True, exist_ok=True)
    logger = logging.getLogger("buscavet.geo_calibration")
    logger.setLevel(logging.INFO)
    logger.handlers.clear()

    fmt = logging.Formatter("%(asctime)s [%(levelname)s] %(message)s")
    fh = logging.FileHandler(log_path, encoding="utf-8")
    fh.setFormatter(fmt)
    sh = logging.StreamHandler()
    sh.setFormatter(fmt)
    logger.addHandler(fh)
    logger.addHandler(sh)
    return logger


def run_full_pipeline(
    national_csv: Path,
    pbf_path: Path,
    output_dir: Path,
    rfb_geocoded_path: Optional[Path] = None,
    raw_tags_path: Optional[Path] = None,
    config: Optional[CalibrationConfig] = None,
    force_extract_osm: bool = False,
    location_storage: str = "sparse_file_array",
    uf_filter: Optional[Sequence[str]] = None,
    limit: Optional[int] = None,
    skip_pbf: bool = False,
) -> Tuple[List[EstablishmentRecord], List[CalibrationDecision], Dict[str, object]]:
    """Executa o pipeline completo de calibração em modo simulação (não altera a base ativa)."""
    cfg = config or CalibrationConfig()
    output_dir.mkdir(parents=True, exist_ok=True)
    logger = setup_calibration_logger(output_dir / "logs" / "calibration_run.log")

    t0 = time.perf_counter()
    logger.info("Iniciando BuscaVet Calibração Geográfica (MODO SIMULAÇÃO — base ativa intacta).")
    logger.info("Base nacional: %s", national_csv)

    fieldnames, establishments = load_national_establishments(
        national_csv,
        rfb_geocoded_path=rfb_geocoded_path,
        raw_tags_path=raw_tags_path,
        uf_filter=uf_filter,
        limit=limit,
    )
    logger.info("Estabelecimentos carregados: %d", len(establishments))

    cache_db = output_dir / "osm_evidence_cache.duckdb"
    evidence_store: Optional[OsmEvidenceStore] = None

    if skip_pbf:
        evidence_store = OsmEvidenceStore(stats={"mode": "skip_pbf", "extracted_entrances": 0, "extracted_buildings": 0, "extracted_roads": 0})
    else:
        if not force_extract_osm and cache_db.exists():
            logger.info("Tentando carregar cache de evidências OSM em %s...", cache_db)
            evidence_store = load_evidence_cache_duckdb(cache_db, pbf_path=pbf_path)
            if evidence_store is not None:
                logger.info(
                    "Cache OSM carregado: %d entradas, %d edifícios, %d vias.",
                    len(evidence_store.entrances),
                    len(evidence_store.buildings),
                    len(evidence_store.roads),
                )

        if evidence_store is None:
            logger.info("Extraindo evidências OSM de %s (storage=%s)...", pbf_path, location_storage)
            evidence_store = extract_osm_evidence_from_pbf(
                pbf_path=pbf_path,
                establishments=establishments,
                location_storage=location_storage,
                cache_dir=output_dir,
            )
            logger.info("Extração OSM concluída em %.2fs: %s", evidence_store.stats.get("extraction_seconds", 0), evidence_store.stats)
            if not uf_filter and limit is None:
                save_evidence_cache_duckdb(evidence_store, cache_db)
                logger.info("Cache DuckDB gravado em %s", cache_db)

    calibrated_at = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    logger.info("Executando algoritmo de associação espacial e classificação de confiança...")
    decisions = run_calibration_simulation(establishments, evidence_store, cfg, calibrated_at=calibrated_at)

    # Integridade básica
    assert len(decisions) == len(establishments), "Contagem de decisões diverge da base de entrada."
    for est, dec in zip(establishments, decisions):
        assert dec.latitude_original == est.latitude_original
        assert dec.longitude_original == est.longitude_original
        assert dec.latitude_active == est.latitude_original, "Modo simulação não pode alterar latitude_active."
        assert dec.longitude_active == est.longitude_original, "Modo simulação não pode alterar longitude_active."
        if dec.latitude_calibrated is not None:
            assert is_valid_brazil_coord(dec.latitude_calibrated, dec.longitude_calibrated)

    candidates_csv = output_dir / "buscavet_estabelecimentos_calibrated_candidates.csv"
    write_candidates_csv(candidates_csv, fieldnames, establishments, decisions)
    logger.info("Base de coordenadas candidatas gravada em %s", candidates_csv)

    audit_csv = output_dir / "audit_base.csv"
    audit_count = write_audit_base_csv(audit_csv, establishments, decisions, include_unchanged=False)
    logger.info("Base de auditoria gravada em %s (%d casos com eventos/candidatos)", audit_csv, audit_count)

    reports_dir = output_dir / "reports"
    summary = generate_reports(reports_dir, establishments, decisions, evidence_store.stats, cfg, simulation_mode=True)
    logger.info("Relatórios gerados em %s em %.2fs totais.", reports_dir, time.perf_counter() - t0)

    return establishments, decisions, summary
