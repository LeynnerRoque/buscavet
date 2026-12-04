#!/usr/bin/env python3
"""
BuscaVet — Extrator Nacional da Base Pública de CNPJ da Receita Federal (CNAE 7500-1/00).

Baixa os arquivos oficiais mais recentes de Dados Abertos do CNPJ (Receita Federal do Brasil):
  - Municipios.zip
  - Estabelecimentos0..9.zip
  - Empresas0..9.zip

Filtra em streaming (sem descompactar dezenas de GB em disco) exclusivamente:
  - Situação cadastral = 02 (ATIVA)
  - CNAE fiscal principal = 7500100 (Atividades veterinárias)
  - UF brasileira válida (26 estados + DF)

Em seguida (salvo --skip-geocode), geocodifica os endereços localmente via `geocodebr`
(IPEA + IBGE CNEFE 2022 + DuckDB), preservando transparência integral sobre a precisão
geográfica obtida.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import csv
import io
import os
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from typing import Dict, List, Set, Tuple

import requests


RFB_WEBDAV_BASE = "https://arquivos.receitafederal.gov.br/public.php/dav/files/YggdBLfdninEJX9/"
RFB_HOST = "https://arquivos.receitafederal.gov.br"
TARGET_CNAE = "7500100"
TARGET_CNAE_BYTES = b"7500100"

VALID_UFS = {
    "AC", "AL", "AP", "AM", "BA", "CE", "DF", "ES", "GO", "MA", "MT", "MS",
    "MG", "PA", "PB", "PR", "PE", "PI", "RJ", "RN", "RS", "RO", "RR", "SC",
    "SP", "SE", "TO",
}

RAW_OUTPUT_COLUMNS = [
    "cnpj",
    "cnpj_basico",
    "matriz_filial",
    "nome_fantasia",
    "razao_social",
    "data_inicio_atividade",
    "cnae_principal",
    "cnae_secundaria",
    "tipo_logradouro",
    "logradouro",
    "numero",
    "complemento",
    "bairro",
    "cep",
    "uf",
    "codigo_municipio_rfb",
    "municipio",
    "ddd_1",
    "telefone_1",
    "ddd_2",
    "telefone_2",
    "email",
    "rfb_referencia",
]


def discover_latest_rfb_release(preferred_period: str = "") -> Tuple[str, Dict[str, Tuple[str, int]]]:
    """Descobre a pasta mensal mais recente (AAAA-MM) e os tamanhos dos ZIPs oficiais da RFB."""
    ns = {"d": "DAV:"}
    r = requests.request("PROPFIND", RFB_WEBDAV_BASE, headers={"Depth": "1"}, timeout=45)
    r.raise_for_status()
    root = ET.fromstring(r.content)
    folders = sorted(
        el.text.rstrip("/")
        for el in root.findall(".//d:href", ns)
        if el.text and "/202" in el.text
    )
    if not folders:
        raise RuntimeError("Nenhuma pasta mensal encontrada no repositório oficial da Receita Federal.")

    if preferred_period:
        matches = [f for f in folders if f.endswith("/" + preferred_period)]
        if not matches:
            raise RuntimeError(f"Período RFB '{preferred_period}' não encontrado. Disponíveis: {folders[-5:]}")
        chosen = matches[-1]
    else:
        chosen = folders[-1]

    period = chosen.split("/")[-1]
    r2 = requests.request("PROPFIND", RFB_HOST + chosen + "/", headers={"Depth": "1"}, timeout=45)
    r2.raise_for_status()
    root2 = ET.fromstring(r2.content)

    files: Dict[str, Tuple[str, int]] = {}
    for resp in root2.findall(".//d:response", ns):
        href_el = resp.find("d:href", ns)
        size_el = resp.find(".//d:getcontentlength", ns)
        if href_el is None or not href_el.text:
            continue
        name = href_el.text.rstrip("/").split("/")[-1]
        if name.endswith(".zip"):
            size = int(size_el.text) if size_el is not None and size_el.text else 0
            files[name] = (RFB_HOST + href_el.text, size)

    return period, files


def download_with_resume(url: str, dest: Path, expected_size: int, max_retries: int = 5) -> Path:
    """Baixa um arquivo com suporte a retomada (HTTP Range) e validação de tamanho."""
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and expected_size > 0 and dest.stat().st_size == expected_size:
        return dest

    for attempt in range(1, max_retries + 1):
        try:
            existing = dest.stat().st_size if dest.exists() else 0
            if expected_size > 0 and existing > expected_size:
                dest.unlink()
                existing = 0

            headers = {"User-Agent": "BuscaVet/1.0 (Dados Abertos RFB)"}
            mode = "wb"
            if existing > 0:
                headers["Range"] = f"bytes={existing}-"
                mode = "ab"

            with requests.get(url, headers=headers, stream=True, timeout=(30, 120)) as resp:
                if resp.status_code == 416:
                    # Já completo ou inválido
                    if expected_size > 0 and existing == expected_size:
                        return dest
                    dest.unlink(missing_ok=True)
                    continue
                if resp.status_code == 200 and existing > 0:
                    # Servidor ignorou Range, reinicia do zero
                    mode = "wb"
                    existing = 0
                resp.raise_for_status()

                with dest.open(mode) as fh:
                    for chunk in resp.iter_content(chunk_size=1024 * 512):
                        if chunk:
                            fh.write(chunk)

            final_size = dest.stat().st_size
            if expected_size == 0 or final_size == expected_size:
                print(f"[RFB] Download OK: {dest.name} ({final_size / (1024 * 1024):.1f} MB)")
                return dest
            print(f"[RFB] Tamanho parcial em {dest.name}: {final_size}/{expected_size} (tentativa {attempt}/{max_retries})")
        except Exception as exc:
            print(f"[RFB] Erro ao baixar {dest.name} (tentativa {attempt}/{max_retries}): {exc}")
            time.sleep(min(15, attempt * 3))

    raise RuntimeError(f"Falha ao baixar {dest.name} após {max_retries} tentativas.")


def download_all_needed(period: str, remote_files: Dict[str, Tuple[str, int]], raw_dir: Path, workers: int) -> Path:
    period_dir = raw_dir / period
    period_dir.mkdir(parents=True, exist_ok=True)

    needed_names = ["Municipios.zip"]
    needed_names += [f"Estabelecimentos{i}.zip" for i in range(10)]
    needed_names += [f"Empresas{i}.zip" for i in range(10)]

    tasks = []
    for name in needed_names:
        if name not in remote_files:
            raise RuntimeError(f"Arquivo esperado ausente na RFB ({period}): {name}")
        url, size = remote_files[name]
        dest = period_dir / name
        if dest.exists() and size > 0 and dest.stat().st_size == size:
            print(f"[RFB] Já em cache: {name} ({size / (1024 * 1024):.1f} MB)")
            continue
        tasks.append((url, dest, size))

    if tasks:
        total_mb = sum(sz for _, _, sz in tasks) / (1024 * 1024)
        print(f"[RFB] Baixando {len(tasks)} arquivos ({total_mb:.1f} MB) com {workers} conexões paralelas...")
        with concurrent.futures.ThreadPoolExecutor(max_workers=workers) as pool:
            futs = [pool.submit(download_with_resume, url, dest, sz) for url, dest, sz in tasks]
            for fut in concurrent.futures.as_completed(futs):
                fut.result()

    return period_dir


def load_municipalities(period_dir: Path) -> Dict[str, str]:
    mun_zip = period_dir / "Municipios.zip"
    mapping: Dict[str, str] = {}
    with zipfile.ZipFile(mun_zip, "r") as zf:
        member = zf.namelist()[0]
        with zf.open(member, "r") as raw_fh:
            text_fh = io.TextIOWrapper(raw_fh, encoding="cp1252", errors="replace")
            for row in csv.reader(text_fh, delimiter=";", quotechar='"'):
                if len(row) >= 2:
                    mapping[row[0].strip()] = row[1].strip()
    return mapping


def stream_estabelecimentos(period_dir: Path, municipalities: Dict[str, str], period: str) -> List[Dict[str, str]]:
    """
    Varre Estabelecimentos0..9.zip em streaming com pré-filtro em bytes `b'7500100'`,
    selecionando apenas CNAE principal 7500100 + Situação Cadastral 02 (ATIVA) + UF BR.
    """
    records: List[Dict[str, str]] = []
    seen_cnpjs: Set[str] = set()
    total_lines = 0
    t0 = time.perf_counter()

    for idx in range(10):
        zpath = period_dir / f"Estabelecimentos{idx}.zip"
        part_matched = 0
        with zipfile.ZipFile(zpath, "r") as zf:
            member = zf.namelist()[0]
            with zf.open(member, "r") as raw_fh:
                for raw_line in raw_fh:
                    total_lines += 1
                    if TARGET_CNAE_BYTES not in raw_line:
                        continue
                    line = raw_line.decode("cp1252", errors="replace")
                    row = next(csv.reader([line], delimiter=";", quotechar='"'))
                    if len(row) < 28:
                        continue
                    situacao = row[5].strip()
                    cnae_principal = row[11].strip()
                    uf = row[19].strip().upper()
                    if situacao != "02" or cnae_principal != TARGET_CNAE or uf not in VALID_UFS:
                        continue

                    cnpj_basico = row[0].strip().zfill(8)
                    cnpj_ordem = row[1].strip().zfill(4)
                    cnpj_dv = row[2].strip().zfill(2)
                    cnpj = f"{cnpj_basico}{cnpj_ordem}{cnpj_dv}"
                    if cnpj in seen_cnpjs:
                        continue
                    seen_cnpjs.add(cnpj)

                    cod_mun = row[20].strip()
                    records.append({
                        "cnpj": cnpj,
                        "cnpj_basico": cnpj_basico,
                        "matriz_filial": row[3].strip(),
                        "nome_fantasia": row[4].strip(),
                        "razao_social": "",
                        "data_inicio_atividade": row[10].strip(),
                        "cnae_principal": cnae_principal,
                        "cnae_secundaria": row[12].strip(),
                        "tipo_logradouro": row[13].strip(),
                        "logradouro": row[14].strip(),
                        "numero": row[15].strip(),
                        "complemento": row[16].strip(),
                        "bairro": row[17].strip(),
                        "cep": row[18].strip(),
                        "uf": uf,
                        "codigo_municipio_rfb": cod_mun,
                        "municipio": municipalities.get(cod_mun, ""),
                        "ddd_1": row[21].strip(),
                        "telefone_1": row[22].strip(),
                        "ddd_2": row[23].strip(),
                        "telefone_2": row[24].strip(),
                        "email": row[27].strip(),
                        "rfb_referencia": period,
                    })
                    part_matched += 1
        print(f"[RFB] Estabelecimentos{idx}.zip processado | +{part_matched:,} ativos CNAE 7500-1/00 (acumulado: {len(records):,})")

    print(f"[RFB] Total de estabelecimentos ativos CNAE 7500-1/00: {len(records):,} (de {total_lines:,} linhas em {time.perf_counter() - t0:.1f}s)")
    return records


def enrich_razao_social(period_dir: Path, records: List[Dict[str, str]]) -> int:
    """Enriquece razão social a partir de Empresas0..9.zip apenas para os cnpj_basico filtrados."""
    needed_bytes: Set[bytes] = {r["cnpj_basico"].encode("ascii") for r in records}
    razao_by_basico: Dict[str, str] = {}
    t0 = time.perf_counter()

    for idx in range(10):
        zpath = period_dir / f"Empresas{idx}.zip"
        with zipfile.ZipFile(zpath, "r") as zf:
            member = zf.namelist()[0]
            with zf.open(member, "r") as raw_fh:
                for raw_line in raw_fh:
                    # Formato padrão RFB: "12345678";"RAZAO SOCIAL";...
                    semi = raw_line.find(b";")
                    if semi <= 0:
                        continue
                    key = raw_line[:semi].strip(b'" \t')
                    if key not in needed_bytes:
                        continue
                    line = raw_line.decode("cp1252", errors="replace")
                    row = next(csv.reader([line], delimiter=";", quotechar='"'))
                    if len(row) >= 2:
                        razao_by_basico[row[0].strip().zfill(8)] = row[1].strip()

    filled = 0
    for rec in records:
        rs = razao_by_basico.get(rec["cnpj_basico"], "")
        if rs:
            rec["razao_social"] = rs
            filled += 1
    print(f"[RFB] Razão social enriquecida em {filled:,}/{len(records):,} registros em {time.perf_counter() - t0:.1f}s")
    return filled


def geocode_single_chunk(chunk_in: Path, chunk_out: Path) -> None:
    """Geocodifica um lote isolado (1 UF / subconjunto de municípios) com baixo consumo de RAM."""
    import pandas as pd
    from geocodebr import definir_campos, geocode

    df = pd.read_csv(chunk_in, dtype=str).fillna("")
    df["logradouro_completo"] = (
        df["tipo_logradouro"].str.strip() + " " + df["logradouro"].str.strip()
    ).str.strip()

    campos = definir_campos(
        estado="uf",
        municipio="municipio",
        logradouro="logradouro_completo",
        numero="numero",
        cep="cep",
        localidade="bairro",
    )
    geo = geocode(
        enderecos=df,
        campos_endereco=campos,
        resultado_completo=False,
        resolver_empates=True,
        verboso=False,
        cache=True,
        n_cores=2,
    )
    if hasattr(geo, "to_pandas"):
        geo = geo.to_pandas()
    geo.to_csv(chunk_out, index=False, encoding="utf-8")


def geocode_rfb_csv(raw_csv_path: Path, geocoded_csv_path: Path, max_rows_per_chunk: int = 2500) -> None:
    """
    Geocodifica todos os estabelecimentos da RFB em lotes isolados por UF/município
    via subprocesso Python (evita pico de RAM ~10 GB no DuckDB em nível nacional).
    """
    import pandas as pd

    t0 = time.perf_counter()
    df = pd.read_csv(raw_csv_path, dtype=str).fillna("")
    print(f"[RFB] Preparando geocodificação em lotes isolados de {len(df):,} estabelecimentos via geocodebr (IBGE CNEFE)...")

    chunks_dir = raw_csv_path.parent / "geo_chunks"
    chunks_dir.mkdir(parents=True, exist_ok=True)

    # Agrupa por UF e divide UFs grandes por conjuntos de municípios (<= max_rows_per_chunk)
    chunk_specs: List[Tuple[str, Path, Path, int]] = []
    for uf, uf_df in df.groupby("uf", sort=True):
        muni_groups = list(uf_df.groupby("municipio", sort=True))
        cur_frames: List[pd.DataFrame] = []
        cur_rows = 0
        part_idx = 0

        for _, mdf in muni_groups:
            if cur_frames and cur_rows + len(mdf) > max_rows_per_chunk:
                part_idx += 1
                label = f"{uf}_{part_idx:02d}"
                in_p = chunks_dir / f"in_{label}.csv"
                out_p = chunks_dir / f"out_{label}.csv"
                pd.concat(cur_frames, ignore_index=True).to_csv(in_p, index=False, encoding="utf-8")
                chunk_specs.append((label, in_p, out_p, cur_rows))
                cur_frames = []
                cur_rows = 0
            cur_frames.append(mdf)
            cur_rows += len(mdf)

        if cur_frames:
            part_idx += 1
            label = f"{uf}_{part_idx:02d}"
            in_p = chunks_dir / f"in_{label}.csv"
            out_p = chunks_dir / f"out_{label}.csv"
            pd.concat(cur_frames, ignore_index=True).to_csv(in_p, index=False, encoding="utf-8")
            chunk_specs.append((label, in_p, out_p, cur_rows))

    print(f"[RFB] Total de lotes gerados: {len(chunk_specs)}")
    script_self = Path(__file__).resolve()

    for idx, (label, in_p, out_p, nrows) in enumerate(chunk_specs, start=1):
        if out_p.exists() and out_p.stat().st_size > 0:
            print(f"[RFB] Lote {idx}/{len(chunk_specs)} ({label}, {nrows:,} reg.) já em cache.")
            continue
        ct0 = time.perf_counter()
        proc = subprocess.run(
            [sys.executable, str(script_self), "--geocode-chunk-in", str(in_p), "--geocode-chunk-out", str(out_p)],
            capture_output=True,
            text=True,
        )
        if proc.returncode != 0:
            print(f"[RFB] ERRO no lote {label}: {proc.stderr[-600:]}")
            raise RuntimeError(f"Falha na geocodificação do lote {label}")
        print(f"[RFB] Lote {idx}/{len(chunk_specs)} ({label}, {nrows:,} reg.) OK em {time.perf_counter() - ct0:.1f}s")

    merged = pd.concat(
        [pd.read_csv(out_p, dtype=str) for _, _, out_p, _ in chunk_specs],
        ignore_index=True,
    )
    merged.to_csv(geocoded_csv_path, index=False, encoding="utf-8")

    valid = merged["lat"].notna() & (merged["lat"].astype(str).str.strip() != "")
    print(f"[RFB] Geocodificação nacional concluída em {time.perf_counter() - t0:.1f}s | Coordenadas obtidas: {int(valid.sum()):,}/{len(merged):,}")
    if "precisao" in merged.columns:
        print("[RFB] Distribuição por precisão geográfica (IBGE CNEFE):")
        for k, v in merged["precisao"].fillna("NAO_GEOCODIFICADO").replace("", "NAO_GEOCODIFICADO").value_counts().items():
            print(f"  - {k}: {v:,}")


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Baixa, filtra e geocodifica clínicas veterinárias da Receita Federal (CNAE 7500-1/00).")
    parser.add_argument("--raw-dir", type=Path, default=repo_root / "data" / "raw" / "rfb")
    parser.add_argument("--period", type=str, default="", help="Período AAAA-MM específico (opcional; padrão = mais recente)")
    parser.add_argument("--workers", type=int, default=3, help="Downloads paralelos")
    parser.add_argument("--skip-download", action="store_true", help="Usa ZIPs já baixados em data/raw/rfb")
    parser.add_argument("--skip-extract", action="store_true", help="Usa rfb_veterinary_raw.csv já extraído")
    parser.add_argument("--skip-geocode", action="store_true", help="Para após gerar rfb_veterinary_raw.csv")
    parser.add_argument("--geocode-chunk-in", type=Path, default=None, help=argparse.SUPPRESS)
    parser.add_argument("--geocode-chunk-out", type=Path, default=None, help=argparse.SUPPRESS)
    args = parser.parse_args()

    if args.geocode_chunk_in is not None and args.geocode_chunk_out is not None:
        geocode_single_chunk(args.geocode_chunk_in, args.geocode_chunk_out)
        return 0

    args.raw_dir.mkdir(parents=True, exist_ok=True)
    raw_csv = args.raw_dir / "rfb_veterinary_raw.csv"
    geocoded_csv = args.raw_dir / "rfb_veterinary_geocoded.csv"

    if not args.skip_extract:
        if not args.skip_download:
            period, remote_files = discover_latest_rfb_release(args.period)
            print(f"[RFB] Versão oficial detectada: {period}")
            period_dir = download_all_needed(period, remote_files, args.raw_dir, max(1, args.workers))
        else:
            subdirs = sorted([p for p in args.raw_dir.iterdir() if p.is_dir() and p.name.startswith("202")])
            if not subdirs:
                raise RuntimeError("Nenhuma pasta AAAA-MM encontrada em data/raw/rfb")
            period_dir = subdirs[-1]
            period = period_dir.name

        municipalities = load_municipalities(period_dir)
        print(f"[RFB] Tabela de municípios carregada: {len(municipalities):,} municípios")
        records = stream_estabelecimentos(period_dir, municipalities, period)
        enrich_razao_social(period_dir, records)

        with raw_csv.open("w", encoding="utf-8", newline="") as fh:
            writer = csv.DictWriter(fh, fieldnames=RAW_OUTPUT_COLUMNS)
            writer.writeheader()
            writer.writerows(records)
        print(f"[RFB] Base intermediária salva em: {raw_csv} ({len(records):,} registros)")

    if not args.skip_geocode:
        geocode_rfb_csv(raw_csv, geocoded_csv)

    return 0


if __name__ == "__main__":
    sys.exit(main())
