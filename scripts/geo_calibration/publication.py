"""Publicação controlada de coordenadas ativas, aplicação de revisão manual, histórico e rollback.

Regras de segurança:
  - Nunca sobrescreve `latitude_original` / `longitude_original`.
  - Nunca altera registros originais do CNPJ.
  - Sempre gera snapshot imutável da base ativa antes de publicar.
  - Verifica integridade (SHA-256, coordenadas válidas no Brasil, IDs únicos).
  - Permite rollback completo e auditável para qualquer versão anterior.
"""

from __future__ import annotations

import csv
import datetime as dt
import hashlib
import json
import shutil
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Set

from .calibration_engine import CALIBRATION_COLUMNS
from .models import GeoStatus, is_valid_brazil_coord
from .normalization import haversine_meters


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def _append_history(history_dir: Path, entry: Dict[str, object]) -> None:
    history_dir.mkdir(parents=True, exist_ok=True)
    log_file = history_dir / "calibration_history.jsonl"
    with log_file.open("a", encoding="utf-8") as f:
        f.write(json.dumps(entry, ensure_ascii=False) + "\n")


def load_history(history_dir: Path) -> List[Dict[str, object]]:
    log_file = history_dir / "calibration_history.jsonl"
    if not log_file.exists():
        return []
    entries: List[Dict[str, object]] = []
    with log_file.open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                entries.append(json.loads(line))
    return entries


def apply_manual_reviews(
    candidates_csv: Path,
    decisions_json: Path,
    output_csv: Optional[Path] = None,
    reviewer: str = "manual_reviewer",
) -> Dict[str, int]:
    """Aplica decisões de revisão manual exportadas da auditoria visual na base de candidatos."""
    payload = json.loads(decisions_json.read_text(encoding="utf-8"))
    raw_decisions = payload.get("decisions", payload if isinstance(payload, list) else [])
    by_internal = {
        str(d["id_interno"]).strip(): d
        for d in raw_decisions
        if isinstance(d, dict) and d.get("id_interno")
    }

    target_out = output_csv or candidates_csv
    now_ts = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    stats = {"approved": 0, "kept_original": 0, "custom_coords": 0, "unchanged": 0}

    with candidates_csv.open("r", encoding="utf-8-sig", newline="") as f:
        reader = csv.DictReader(f)
        fieldnames = list(reader.fieldnames or [])
        rows = list(reader)

    for row in rows:
        iid = (row.get("id_interno") or "").strip()
        rev = by_internal.get(iid)
        if not rev:
            stats["unchanged"] += 1
            continue

        action = str(rev.get("action", "")).upper()
        lat_orig = float(row["latitude_original"])
        lon_orig = float(row["longitude_original"])

        if action == "APPROVE_CANDIDATE" and row.get("latitude_calibrated") and row.get("longitude_calibrated"):
            lat_c = float(row["latitude_calibrated"])
            lon_c = float(row["longitude_calibrated"])
            if is_valid_brazil_coord(lat_c, lon_c):
                row["geo_status"] = GeoStatus.CONFIRMED_ENTRY.value
                row["entry_verified"] = "true"
                row["geo_confidence"] = f"{max(0.95, float(row.get('geo_confidence') or 0.0)):.4f}"
                row["calibration_method"] = f"MANUAL_APPROVED:{reviewer}"
                row["calibrated_at"] = now_ts
                stats["approved"] += 1
                continue

        if action == "CUSTOM_ENTRANCE" and rev.get("latitude") is not None and rev.get("longitude") is not None:
            lat_c = float(rev["latitude"])
            lon_c = float(rev["longitude"])
            if is_valid_brazil_coord(lat_c, lon_c):
                dist = haversine_meters(lat_orig, lon_orig, lat_c, lon_c)
                row["latitude_calibrated"] = f"{lat_c:.7f}"
                row["longitude_calibrated"] = f"{lon_c:.7f}"
                row["geo_status"] = GeoStatus.CONFIRMED_ENTRY.value
                row["entry_verified"] = "true"
                row["geo_confidence"] = "0.9800"
                row["geo_source"] = f"MANUAL_REVIEW:{reviewer}"
                row["calibration_method"] = "MANUAL_CUSTOM_ENTRANCE"
                row["distance_from_original_meters"] = f"{dist:.2f}"
                row["calibrated_at"] = now_ts
                stats["custom_coords"] += 1
                continue

        if action == "KEEP_ORIGINAL":
            row["latitude_calibrated"] = ""
            row["longitude_calibrated"] = ""
            row["geo_status"] = GeoStatus.ORIGINAL_LOCATION.value
            row["entry_verified"] = "false"
            row["calibration_method"] = f"MANUAL_KEEP_ORIGINAL:{reviewer}"
            row["distance_from_original_meters"] = "0.00"
            row["calibrated_at"] = now_ts
            stats["kept_original"] += 1
            continue

        stats["unchanged"] += 1

    with target_out.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=fieldnames)
        writer.writeheader()
        writer.writerows(rows)

    return stats


def publish_calibration(
    candidates_csv: Path,
    active_csv: Path,
    history_dir: Path,
    allowed_statuses: Sequence[str] = (GeoStatus.CONFIRMED_ENTRY.value,),
    max_displacement_m: float = 80.0,
    dry_run: bool = False,
    operator: str = "buscavet_cli",
) -> Dict[str, object]:
    """Promove coordenadas validadas para `latitude_active`/`longitude_active` com snapshot e rollback."""
    if not candidates_csv.exists():
        raise FileNotFoundError(f"Base de candidatos não encontrada: {candidates_csv}")
    if not active_csv.exists():
        raise FileNotFoundError(f"Base ativa não encontrada: {active_csv}")

    allowed: Set[str] = {s.strip().upper() for s in allowed_statuses}
    if GeoStatus.MANUAL_REVIEW.value in allowed:
        raise ValueError("Registros em MANUAL_REVIEW não podem ser publicados automaticamente.")

    with candidates_csv.open("r", encoding="utf-8-sig", newline="") as f:
        reader = csv.DictReader(f)
        cand_fieldnames = list(reader.fieldnames or [])
        cand_rows = list(reader)

    # Validação de integridade pré-publicação
    seen_ids: Set[str] = set()
    promoted = 0
    retained = 0
    blocked_displacement = 0
    invalid_skipped = 0

    output_fieldnames = list(cand_fieldnames)
    for col in CALIBRATION_COLUMNS:
        if col not in output_fieldnames:
            output_fieldnames.append(col)

    prepared_rows: List[Dict[str, str]] = []
    for row in cand_rows:
        rid = (row.get("id_interno") or row.get("id") or "").strip()
        if not rid or rid in seen_ids:
            raise ValueError(f"Integridade violada: id duplicado ou vazio '{rid}'.")
        seen_ids.add(rid)

        lat_orig = float(row["latitude_original"])
        lon_orig = float(row["longitude_original"])
        if not is_valid_brazil_coord(lat_orig, lon_orig):
            raise ValueError(f"Coordenada original inválida para {rid}: ({lat_orig}, {lon_orig})")

        status = (row.get("geo_status") or GeoStatus.ORIGINAL_LOCATION.value).strip().upper()
        lat_cal_s = (row.get("latitude_calibrated") or "").strip()
        lon_cal_s = (row.get("longitude_calibrated") or "").strip()

        out = dict(row)
        # Garante imutabilidade absoluta das coordenadas originais
        out["latitude_original"] = f"{lat_orig:.7f}"
        out["longitude_original"] = f"{lon_orig:.7f}"

        promote_this = False
        if status in allowed and lat_cal_s and lon_cal_s:
            lat_cal = float(lat_cal_s)
            lon_cal = float(lon_cal_s)
            if not is_valid_brazil_coord(lat_cal, lon_cal):
                invalid_skipped += 1
            else:
                dist = haversine_meters(lat_orig, lon_orig, lat_cal, lon_cal)
                if dist <= max_displacement_m:
                    promote_this = True
                else:
                    blocked_displacement += 1

        if promote_this:
            out["latitude_active"] = f"{float(lat_cal_s):.7f}"
            out["longitude_active"] = f"{float(lon_cal_s):.7f}"
            out["latitude"] = out["latitude_active"]
            out["longitude"] = out["longitude_active"]
            promoted += 1
        else:
            out["latitude_active"] = f"{lat_orig:.7f}"
            out["longitude_active"] = f"{lon_orig:.7f}"
            out["latitude"] = out["latitude_active"]
            out["longitude"] = out["longitude_active"]
            retained += 1

        prepared_rows.append(out)

    version_id = dt.datetime.now(dt.timezone.utc).strftime("cal_%Y%m%dT%H%M%SZ")
    sha_before = sha256_file(active_csv)

    result: Dict[str, object] = {
        "version_id": version_id,
        "event": "PUBLISH" if not dry_run else "PUBLISH_DRY_RUN",
        "timestamp_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "operator": operator,
        "dry_run": dry_run,
        "allowed_statuses": sorted(allowed),
        "max_displacement_m": max_displacement_m,
        "total_rows": len(prepared_rows),
        "promoted_active_count": promoted,
        "retained_original_count": retained,
        "blocked_by_displacement_guardrail": blocked_displacement,
        "invalid_candidates_skipped": invalid_skipped,
        "sha256_before": sha_before,
    }

    if dry_run:
        return result

    snapshots_dir = history_dir / "snapshots"
    snapshots_dir.mkdir(parents=True, exist_ok=True)
    snapshot_path = snapshots_dir / f"{version_id}_pre_publish_backup.csv"
    shutil.copy2(active_csv, snapshot_path)

    # Escrita atômica via arquivo temporário
    tmp_path = active_csv.with_suffix(".csv.tmp")
    with tmp_path.open("w", encoding="utf-8", newline="") as f:
        writer = csv.DictWriter(f, fieldnames=output_fieldnames)
        writer.writeheader()
        writer.writerows(prepared_rows)
    tmp_path.replace(active_csv)

    result["snapshot_backup_path"] = str(snapshot_path)
    result["sha256_after"] = sha256_file(active_csv)
    _append_history(history_dir, result)
    return result


def rollback_publication(
    active_csv: Path,
    history_dir: Path,
    version_id: Optional[str] = None,
    operator: str = "buscavet_cli",
) -> Dict[str, object]:
    """Restaura a base ativa exatamente ao snapshot pré-publicação com verificação SHA-256."""
    history = load_history(history_dir)
    pub_entries = [e for e in history if e.get("event") == "PUBLISH" and e.get("snapshot_backup_path")]
    if not pub_entries:
        raise RuntimeError("Nenhuma publicação registrada no histórico para executar rollback.")

    if version_id:
        matches = [e for e in pub_entries if e.get("version_id") == version_id]
        if not matches:
            raise KeyError(f"Versão '{version_id}' não encontrada no histórico de publicações.")
        target_entry = matches[-1]
    else:
        target_entry = pub_entries[-1]

    snapshot_path = Path(str(target_entry["snapshot_backup_path"]))
    if not snapshot_path.exists():
        raise FileNotFoundError(f"Snapshot de backup não encontrado: {snapshot_path}")

    expected_sha = str(target_entry["sha256_before"])
    actual_snap_sha = sha256_file(snapshot_path)
    if actual_snap_sha != expected_sha:
        raise RuntimeError(
            f"Integridade do snapshot comprometida: esperado {expected_sha}, obtido {actual_snap_sha}."
        )

    sha_before_rollback = sha256_file(active_csv) if active_csv.exists() else ""
    tmp_path = active_csv.with_suffix(".csv.rollback.tmp")
    shutil.copy2(snapshot_path, tmp_path)
    tmp_path.replace(active_csv)

    sha_restored = sha256_file(active_csv)
    assert sha_restored == expected_sha, "Checksum pós-rollback diverge do snapshot original."

    event: Dict[str, object] = {
        "event": "ROLLBACK",
        "restored_from_version": target_entry["version_id"],
        "timestamp_utc": dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "operator": operator,
        "snapshot_backup_path": str(snapshot_path),
        "sha256_before_rollback": sha_before_rollback,
        "sha256_restored": sha_restored,
    }
    _append_history(history_dir, event)
    return event
