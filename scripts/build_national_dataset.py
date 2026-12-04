#!/usr/bin/env python3
"""
BuscaVet — Motor de Fusão da Base Nacional Completa (OpenStreetMap Brasil + Receita Federal CNPJ + IBGE CNEFE).

Unifica de forma auditável, sem duplicidades artificiais e sem inventar campos ausentes:
  1) Base extraída do OpenStreetMap Brasil (brazil-latest.osm.pbf — ODbL 1.0);
  2) Base pública de estabelecimentos ativos CNAE 7500-1/00 (Atividades Veterinárias) da
     Receita Federal do Brasil, geocodificados localmente via geocodebr (IPEA + IBGE CNEFE 2022).

Gera os 5 arquivos oficiais em data/national/:
  - buscavet_estabelecimentos.csv
  - buscavet_estabelecimentos.xlsx  (6 abas: Estabelecimentos, Contatos, Funcionamento, Serviços, Cobertura, Auditoria)
  - buscavet_raw_tags.csv           (preservado da extração OSM)
  - buscavet_cobertura_nacional.csv (26 estados + DF + 5 regiões)
  - importacao_log.csv
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import math
import re
import sys
import time
import unicodedata
from collections import Counter, defaultdict
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Set, Tuple

import openpyxl
from openpyxl.cell import WriteOnlyCell
from openpyxl.styles import Alignment, Font, PatternFill


BRAZIL_MIN_LAT = -34.0
BRAZIL_MAX_LAT = 5.5
BRAZIL_MIN_LON = -74.5
BRAZIL_MAX_LON = -34.0

CNPJ_ID_OFFSET = 400_000_000_000_000

UF_INFO: Dict[str, Tuple[str, str]] = {
    "AC": ("Acre", "Norte"),
    "AL": ("Alagoas", "Nordeste"),
    "AP": ("Amapá", "Norte"),
    "AM": ("Amazonas", "Norte"),
    "BA": ("Bahia", "Nordeste"),
    "CE": ("Ceará", "Nordeste"),
    "DF": ("Distrito Federal", "Centro-Oeste"),
    "ES": ("Espírito Santo", "Sudeste"),
    "GO": ("Goiás", "Centro-Oeste"),
    "MA": ("Maranhão", "Nordeste"),
    "MT": ("Mato Grosso", "Centro-Oeste"),
    "MS": ("Mato Grosso do Sul", "Centro-Oeste"),
    "MG": ("Minas Gerais", "Sudeste"),
    "PA": ("Pará", "Norte"),
    "PB": ("Paraíba", "Nordeste"),
    "PR": ("Paraná", "Sul"),
    "PE": ("Pernambuco", "Nordeste"),
    "PI": ("Piauí", "Nordeste"),
    "RJ": ("Rio de Janeiro", "Sudeste"),
    "RN": ("Rio Grande do Norte", "Nordeste"),
    "RS": ("Rio Grande do Sul", "Sul"),
    "RO": ("Rondônia", "Norte"),
    "RR": ("Roraima", "Norte"),
    "SC": ("Santa Catarina", "Sul"),
    "SP": ("São Paulo", "Sudeste"),
    "SE": ("Sergipe", "Nordeste"),
    "TO": ("Tocantins", "Norte"),
}
ALL_UFS_ORDERED = sorted(UF_INFO.keys())
ALL_REGIONS_ORDERED = ["Norte", "Nordeste", "Centro-Oeste", "Sudeste", "Sul"]

TYPE_LABELS: Dict[str, str] = {
    "CLINIC": "Clínica veterinária",
    "HOSPITAL": "Hospital veterinário",
    "OFFICE": "Consultório veterinário",
    "PET_SHOP_VET": "Pet shop com veterinário",
    "EMERGENCY_CENTER": "Pronto-socorro veterinário",
    "OTHER": "Estabelecimento veterinário",
}

CNEFE_PRECISION_MAP: Dict[str, str] = {
    "numero": "ENDERECO_EXATO",
    "numero_aproximado": "NUMERO_APROXIMADO",
    "logradouro": "LOGRADOURO_CNEFE",
    "cep": "CEP_CNEFE",
    "localidade": "BAIRRO_CNEFE",
    "municipio": "MUNICIPIO_IBGE",
}

LOWERCASE_PT_WORDS = {"da", "das", "de", "do", "dos", "e", "em", "na", "nas", "no", "nos", "com", "para", "por"}
PRESERVE_UPPER_WORDS = {
    "ltda", "me", "epp", "eireli", "s/a", "sa", "ss", "s/s", "vet", "pet", "24h",
    "sp", "rj", "mg", "rs", "pr", "sc", "ba", "pe", "ce", "pa", "am", "df", "go",
    "ac", "al", "ap", "es", "ma", "mt", "ms", "pb", "pi", "rn", "ro", "rr", "se", "to",
    "crmv", "uti", "dr", "dra", "ii", "iii",
}

ESTABLISHMENT_CSV_COLUMNS = [
    "id",
    "id_interno",
    "osm_id",
    "osm_type",
    "external_id",
    "cnpj",
    "nome",
    "tipo",
    "tipo_descricao",
    "endereco",
    "bairro",
    "municipio",
    "uf",
    "regiao",
    "cep",
    "latitude",
    "longitude",
    "precisao_geografica",
    "telefone",
    "email",
    "website",
    "whatsapp",
    "horarios",
    "funcionamento_24h",
    "atendimento_emergencia",
    "animais_silvestres",
    "animais_exoticos",
    "cirurgias",
    "internacao",
    "especialidades",
    "servicos",
    "crmv",
    "fonte",
    "data_importacao",
    "data_atualizacao",
    "status_verificacao",
    "possivel_duplicidade",
    "uf_origem",
    "campos_incompletos",
]


def strip_accents(value: str) -> str:
    nfkd = unicodedata.normalize("NFKD", value)
    return "".join(ch for ch in nfkd if not unicodedata.combining(ch))


def normalize_key(value: Optional[str]) -> str:
    if not value:
        return ""
    cleaned = strip_accents(value).lower()
    return re.sub(r"[^a-z0-9]+", " ", cleaned).strip()


def clean_ws(value: Optional[str]) -> str:
    if not value:
        return ""
    return re.sub(r"\s+", " ", value).strip()


def normalize_pt_title(raw: Optional[str]) -> str:
    cleaned = clean_ws(raw)
    if not cleaned:
        return ""
    letters = [ch for ch in cleaned if ch.isalpha()]
    if letters and (all(ch.isupper() for ch in letters) or all(ch.islower() for ch in letters)):
        tokens = cleaned.split(" ")
        out = []
        for idx, token in enumerate(tokens):
            low = token.lower()
            bare = re.sub(r"[^a-z0-9/]", "", low)
            if idx > 0 and low in LOWERCASE_PT_WORDS:
                out.append(low)
            elif bare in PRESERVE_UPPER_WORDS:
                out.append(token.upper())
            else:
                out.append(token[:1].upper() + token[1:].lower())
        return " ".join(out)
    return cleaned


def normalize_cep(raw: Optional[str]) -> str:
    if not raw:
        return ""
    digits = re.sub(r"\D+", "", raw)
    if len(digits) == 8 and digits != "00000000":
        return f"{digits[:5]}-{digits[5:]}"
    return ""


def normalize_rfb_phone(ddd: str, phone: str) -> str:
    d_ddd = re.sub(r"\D+", "", ddd or "")
    d_num = re.sub(r"\D+", "", phone or "")
    if not d_num or set(d_num) == {"0"}:
        return ""
    if len(d_ddd) > 2:
        d_ddd = d_ddd[-2:]
    digits = f"{d_ddd}{d_num}" if len(d_ddd) == 2 and len(d_num) in (8, 9) else d_num
    if len(digits) == 11:
        return f"+55 ({digits[:2]}) {digits[2:7]}-{digits[7:]}"
    if len(digits) == 10:
        return f"+55 ({digits[:2]}) {digits[2:6]}-{digits[6:]}"
    if len(digits) == 9:
        return f"{digits[:5]}-{digits[5:]}"
    if len(digits) == 8:
        return f"{digits[:4]}-{digits[4:]}"
    return ""


def normalize_email(raw: Optional[str]) -> str:
    cleaned = clean_ws(raw).lower()
    if "@" in cleaned and "." in cleaned.split("@")[-1] and " " not in cleaned:
        return cleaned
    return ""


def phone_tail(phone: str) -> str:
    digits = re.sub(r"\D+", "", phone or "")
    return digits[-8:] if len(digits) >= 8 else ""


def haversine_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6_371_000.0
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(min(1.0, math.sqrt(a)))


def names_similar(name_a: str, name_b: str) -> bool:
    na = normalize_key(name_a)
    nb = normalize_key(name_b)
    if not na or not nb:
        return False
    if na == nb:
        return True
    if len(na) >= 6 and (na in nb or nb in na):
        return True
    stop = {
        "clinica", "veterinaria", "hospital", "veterinario", "consultorio",
        "pet", "shop", "centro", "de", "da", "do", "das", "dos", "e",
        "ltda", "me", "epp", "eireli", "servicos", "veterinarios", "veterinarias",
        "atendimento", "medicina", "animal", "animais", "sa", "ss",
    }
    ta = {t for t in na.split() if t not in stop and len(t) > 1}
    tb = {t for t in nb.split() if t not in stop and len(t) > 1}
    if not ta or not tb:
        return False
    return (len(ta & tb) / max(len(ta), len(tb))) >= 0.65


def classify_rfb_type(name: str, razao: str) -> str:
    blob = normalize_key(f"{name} {razao}")
    if "hospital" in blob or "hospvet" in blob:
        return "HOSPITAL"
    if "pronto socorro" in blob or "emergencia" in blob or "urgencia" in blob:
        return "EMERGENCY_CENTER"
    if "consultorio" in blob:
        return "OFFICE"
    if ("pet shop" in blob or "petshop" in blob) and "clinica" not in blob and "hospital" not in blob:
        return "PET_SHOP_VET"
    return "CLINIC"


def build_rfb_address(tipo_logr: str, logr: str, numero: str, complemento: str, bairro: str) -> str:
    street = clean_ws(f"{tipo_logr} {logr}")
    if not street:
        return ""
    street_fmt = normalize_pt_title(street)
    num_clean = clean_ws(numero)
    if num_clean and num_clean.upper() not in {"S/N", "SN", "SEM NUMERO", "0", "00"}:
        first = f"{street_fmt}, {num_clean}"
    else:
        first = street_fmt
    parts = [first]
    comp_clean = normalize_pt_title(complemento)
    if comp_clean:
        parts.append(comp_clean)
    bairro_clean = normalize_pt_title(bairro)
    if bairro_clean:
        parts.append(bairro_clean)
    return " - ".join(parts)


def compute_missing_fields(rec: Dict[str, str]) -> str:
    missing: List[str] = []
    if not rec["nome"]:
        missing.append("nome")
    if not rec["endereco"]:
        missing.append("endereco")
    if not rec["municipio"]:
        missing.append("municipio")
    if not rec["telefone"] and not rec["whatsapp"]:
        missing.append("telefone")
    if not rec["horarios"]:
        missing.append("horarios")
    return "; ".join(missing)


def load_osm_base(osm_csv_path: Path) -> List[Dict[str, str]]:
    records: List[Dict[str, str]] = []
    if not osm_csv_path.exists():
        return records
    with osm_csv_path.open("r", encoding="utf-8", newline="") as fh:
        for row in csv.DictReader(fh):
            # Garante que carregamos apenas registros de origem OSM se já houver fusão anterior
            if row.get("external_id", "").startswith("rfb:"):
                continue
            rec = {col: row.get(col, "") for col in ESTABLISHMENT_CSV_COLUMNS}
            if not rec["precisao_geografica"]:
                rec["precisao_geografica"] = "OSM_EXATO"
            records.append(rec)
    return records


def build_coverage_rows(records: List[Dict[str, str]]) -> Tuple[List[Dict[str, object]], List[Dict[str, object]]]:
    by_uf: Dict[str, List[Dict[str, str]]] = defaultdict(list)
    for rec in records:
        by_uf[rec["uf"] or "NAO_IDENTIFICADO"].append(rec)

    def summarize(level: str, code: str, name: str, region: str, items: List[Dict[str, str]]) -> Dict[str, object]:
        cities = {normalize_key(r["municipio"]) for r in items if r["municipio"]}
        type_counts = Counter(r["tipo"] for r in items)
        from_osm = sum(1 for r in items if r["osm_id"])
        from_rfb = sum(1 for r in items if r["cnpj"])
        with_phone = sum(1 for r in items if r["telefone"] or r["whatsapp"])
        with_hours = sum(1 for r in items if r["horarios"])
        is_24h = sum(1 for r in items if r["funcionamento_24h"] == "true")
        incomplete = sum(1 for r in items if r["campos_incompletos"])
        possible_dups = sum(1 for r in items if r["possivel_duplicidade"])
        return {
            "nivel": level,
            "regiao": region,
            "uf": code,
            "nome_uf": name,
            "total_estabelecimentos": len(items),
            "origem_osm": from_osm,
            "origem_receita_cnpj": from_rfb,
            "municipios_com_registros": len(cities),
            "qtd_clinica": type_counts.get("CLINIC", 0),
            "qtd_hospital": type_counts.get("HOSPITAL", 0),
            "qtd_consultorio": type_counts.get("OFFICE", 0),
            "qtd_pet_shop_vet": type_counts.get("PET_SHOP_VET", 0),
            "qtd_pronto_socorro": type_counts.get("EMERGENCY_CENTER", 0),
            "qtd_outros": type_counts.get("OTHER", 0),
            "com_telefone": with_phone,
            "com_horarios": with_hours,
            "identificados_24h": is_24h,
            "informacoes_incompletas": incomplete,
            "possiveis_duplicidades": possible_dups,
        }

    state_rows = []
    for uf in ALL_UFS_ORDERED:
        full_name, region = UF_INFO[uf]
        state_rows.append(summarize("UF", uf, full_name, region, by_uf.get(uf, [])))
    if by_uf.get("NAO_IDENTIFICADO"):
        state_rows.append(summarize("UF", "N/I", "UF não identificada", "Não identificada", by_uf["NAO_IDENTIFICADO"]))

    region_rows = []
    for region in ALL_REGIONS_ORDERED:
        items = [r for r in records if r["regiao"] == region]
        region_rows.append(summarize("REGIAO", region, region, region, items))
    region_rows.append(summarize("BRASIL", "BR", "Brasil (Total)", "Brasil", records))
    return state_rows, region_rows


def bool_to_excel(val: str) -> Optional[str]:
    return "Sim" if val == "true" else None


def cell_or_none(val: str) -> Optional[str]:
    return val if val != "" else None


def write_styled_header(ws, headers: Sequence[str], widths: Sequence[int]) -> None:
    fill = PatternFill(start_color="1D7B62", end_color="1D7B62", fill_type="solid")
    font = Font(name="Calibri", size=11, bold=True, color="FFFFFF")
    align = Alignment(horizontal="left", vertical="center")
    for idx, width in enumerate(widths, start=1):
        col_letter = openpyxl.utils.get_column_letter(idx)
        ws.column_dimensions[col_letter].width = width
    cells = []
    for text in headers:
        c = WriteOnlyCell(ws, value=text)
        c.fill = fill
        c.font = font
        c.alignment = align
        cells.append(c)
    ws.append(cells)
    ws.freeze_panes = "A2"


def write_excel_streaming(
    path: Path,
    records: List[Dict[str, str]],
    state_rows: List[Dict[str, object]],
    region_rows: List[Dict[str, object]],
) -> None:
    """Escreve planilha Excel de 6 abas em modo write_only (alta velocidade e baixo uso de RAM)."""
    wb = openpyxl.Workbook(write_only=True)

    # 1. Estabelecimentos
    ws_est = wb.create_sheet("Estabelecimentos")
    write_styled_header(
        ws_est,
        [
            "ID Interno", "OSM ID", "OSM Type", "CNPJ", "Nome", "Tipo", "Endereço", "Bairro",
            "Município", "UF", "Região", "CEP", "Latitude", "Longitude",
            "Precisão Geográfica", "CRMV", "Fonte", "Status de verificação",
        ],
        [22, 15, 10, 18, 36, 24, 42, 22, 22, 6, 14, 12, 13, 13, 20, 16, 42, 22],
    )
    for r in records:
        ws_est.append([
            r["id_interno"],
            int(r["osm_id"]) if r["osm_id"] else None,
            cell_or_none(r["osm_type"]),
            cell_or_none(r["cnpj"]),
            cell_or_none(r["nome"]),
            r["tipo_descricao"],
            cell_or_none(r["endereco"]),
            cell_or_none(r["bairro"]),
            cell_or_none(r["municipio"]),
            cell_or_none(r["uf"]),
            cell_or_none(r["regiao"]),
            cell_or_none(r["cep"]),
            float(r["latitude"]),
            float(r["longitude"]),
            cell_or_none(r["precisao_geografica"]),
            cell_or_none(r["crmv"]),
            r["fonte"],
            r["status_verificacao"],
        ])

    # 2. Contatos
    ws_con = wb.create_sheet("Contatos")
    write_styled_header(
        ws_con,
        ["ID Interno", "OSM ID", "OSM Type", "CNPJ", "Nome", "Município", "UF", "Telefone", "WhatsApp", "E-mail", "Website"],
        [22, 15, 10, 18, 36, 22, 6, 24, 22, 30, 34],
    )
    for r in records:
        ws_con.append([
            r["id_interno"],
            int(r["osm_id"]) if r["osm_id"] else None,
            cell_or_none(r["osm_type"]),
            cell_or_none(r["cnpj"]),
            cell_or_none(r["nome"]),
            cell_or_none(r["municipio"]),
            cell_or_none(r["uf"]),
            cell_or_none(r["telefone"]),
            cell_or_none(r["whatsapp"]),
            cell_or_none(r["email"]),
            cell_or_none(r["website"]),
        ])

    # 3. Funcionamento
    ws_fun = wb.create_sheet("Funcionamento")
    write_styled_header(
        ws_fun,
        ["ID Interno", "OSM ID", "OSM Type", "Nome", "Município", "UF", "Horários", "Funcionamento 24 horas", "Atendimento de emergência"],
        [22, 15, 10, 36, 22, 6, 36, 22, 24],
    )
    for r in records:
        ws_fun.append([
            r["id_interno"],
            int(r["osm_id"]) if r["osm_id"] else None,
            cell_or_none(r["osm_type"]),
            cell_or_none(r["nome"]),
            cell_or_none(r["municipio"]),
            cell_or_none(r["uf"]),
            cell_or_none(r["horarios"]),
            bool_to_excel(r["funcionamento_24h"]),
            bool_to_excel(r["atendimento_emergencia"]),
        ])

    # 4. Serviços
    ws_srv = wb.create_sheet("Serviços")
    write_styled_header(
        ws_srv,
        [
            "ID Interno", "OSM ID", "OSM Type", "Nome", "Tipo", "Município", "UF",
            "Atendimento de emergência", "Atendimento de animais silvestres",
            "Atendimento de animais exóticos", "Cirurgias", "Internação",
            "Especialidades", "Serviços", "CRMV",
        ],
        [22, 15, 10, 36, 24, 22, 6, 22, 26, 24, 12, 12, 30, 34, 16],
    )
    for r in records:
        ws_srv.append([
            r["id_interno"],
            int(r["osm_id"]) if r["osm_id"] else None,
            cell_or_none(r["osm_type"]),
            cell_or_none(r["nome"]),
            r["tipo_descricao"],
            cell_or_none(r["municipio"]),
            cell_or_none(r["uf"]),
            bool_to_excel(r["atendimento_emergencia"]),
            bool_to_excel(r["animais_silvestres"]),
            bool_to_excel(r["animais_exoticos"]),
            bool_to_excel(r["cirurgias"]),
            bool_to_excel(r["internacao"]),
            cell_or_none(r["especialidades"]),
            cell_or_none(r["servicos"]),
            cell_or_none(r["crmv"]),
        ])

    # 5. Cobertura
    ws_cob = wb.create_sheet("Cobertura")
    write_styled_header(
        ws_cob,
        [
            "Nível", "Região", "UF", "Nome", "Total de Estabelecimentos",
            "Origem OSM", "Origem Receita CNPJ", "Municípios com Registros",
            "Clínicas", "Hospitais", "Consultórios", "Pet Shops c/ Vet",
            "Pronto-Socorros", "Outros", "Com Telefone", "Com Horários",
            "Identificados 24h", "Informações Incompletas", "Possíveis Duplicidades",
        ],
        [10, 14, 6, 24, 22, 14, 20, 22, 12, 12, 14, 16, 16, 10, 14, 14, 16, 22, 20],
    )
    for row in region_rows + state_rows:
        ws_cob.append([
            row["nivel"], row["regiao"], row["uf"], row["nome_uf"],
            row["total_estabelecimentos"], row["origem_osm"], row["origem_receita_cnpj"],
            row["municipios_com_registros"], row["qtd_clinica"], row["qtd_hospital"],
            row["qtd_consultorio"], row["qtd_pet_shop_vet"], row["qtd_pronto_socorro"],
            row["qtd_outros"], row["com_telefone"], row["com_horarios"],
            row["identificados_24h"], row["informacoes_incompletas"], row["possiveis_duplicidades"],
        ])
    ws_cob.append([])
    ws_cob.append([
        "NOTA METODOLÓGICA:",
        "Fontes oficiais integradas: OpenStreetMap Brasil (© contribuidores do OpenStreetMap — ODbL 1.0) e Dados Abertos de CNPJ da Receita Federal do Brasil (CNAE Principal 7500-1/00 — Atividades Veterinárias, Situação Ativa), geocodificados via geocodebr (IPEA / IBGE CNEFE 2022). Valores ausentes permanecem vazios; municípios sem registros não implicam necessariamente inexistência de atendimento veterinário local.",
    ])

    # 6. Auditoria
    ws_aud = wb.create_sheet("Auditoria")
    write_styled_header(
        ws_aud,
        [
            "ID Interno", "OSM ID", "OSM Type", "External ID", "CNPJ", "Nome",
            "Município", "UF", "Origem UF", "Precisão Geográfica", "Fonte",
            "Data de importação", "Data de atualização",
            "Status de verificação", "Possível duplicidade", "Campos incompletos",
        ],
        [22, 15, 10, 24, 18, 36, 22, 6, 14, 20, 44, 22, 22, 22, 28, 34],
    )
    for r in records:
        ws_aud.append([
            r["id_interno"],
            int(r["osm_id"]) if r["osm_id"] else None,
            cell_or_none(r["osm_type"]),
            r["external_id"],
            cell_or_none(r["cnpj"]),
            cell_or_none(r["nome"]),
            cell_or_none(r["municipio"]),
            cell_or_none(r["uf"]),
            cell_or_none(r["uf_origem"]),
            cell_or_none(r["precisao_geografica"]),
            r["fonte"],
            r["data_importacao"],
            r["data_atualizacao"],
            r["status_verificacao"],
            cell_or_none(r["possivel_duplicidade"]),
            cell_or_none(r["campos_incompletos"]),
        ])

    wb.save(path)


def flag_possible_geo_duplicates(records: List[Dict[str, str]], radius_m: float = 50.0) -> int:
    """Sinaliza possíveis duplicidades geográficas (<= 50m + nome/telefone semelhante) sem apagar clínicas distintas."""
    cell_size = 0.002
    grid: Dict[Tuple[int, int], List[int]] = defaultdict(list)
    for idx, rec in enumerate(records):
        lat = float(rec["latitude"])
        lon = float(rec["longitude"])
        grid[(int(math.floor(lat / cell_size)), int(math.floor(lon / cell_size)))].append(idx)

    flagged = 0
    for idx, rec in enumerate(records):
        lat = float(rec["latitude"])
        lon = float(rec["longitude"])
        cx = int(math.floor(lat / cell_size))
        cy = int(math.floor(lon / cell_size))
        my_tail = phone_tail(rec["telefone"])
        candidates: List[str] = []

        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                bucket = grid.get((cx + dx, cy + dy))
                if not bucket:
                    continue
                for other_idx in bucket:
                    if other_idx == idx:
                        continue
                    other = records[other_idx]
                    # Não marca como duplicidade empresas distintas com CNPJs diferentes no mesmo prédio/shopping
                    if rec["cnpj"] and other["cnpj"] and rec["cnpj"][:8] != other["cnpj"][:8]:
                        if not names_similar(rec["nome"], other["nome"]):
                            continue
                    dist = haversine_meters(lat, lon, float(other["latitude"]), float(other["longitude"]))
                    if dist <= radius_m:
                        same_phone = bool(my_tail) and my_tail == phone_tail(other["telefone"])
                        if same_phone or names_similar(rec["nome"], other["nome"]):
                            candidates.append(f"{other['id_interno']} ({int(round(dist))}m)")
        if candidates:
            rec["possivel_duplicidade"] = "; ".join(sorted(set(candidates))[:5])
            flagged += 1
    return flagged


def run_fusion(osm_csv: Path, rfb_geocoded_csv: Path, output_dir: Path) -> None:
    t0 = time.perf_counter()
    import_iso = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    output_dir.mkdir(parents=True, exist_ok=True)

    osm_records = load_osm_base(osm_csv)
    print(f"[Fusão] Registros OpenStreetMap carregados: {len(osm_records):,}")

    # Índice espacial sobre registros OSM para enriquecimento e deduplicação OSM <-> RFB
    osm_cell = 0.004  # ~440m
    osm_grid: Dict[Tuple[int, int], List[Dict[str, str]]] = defaultdict(list)
    for rec in osm_records:
        lat = float(rec["latitude"])
        lon = float(rec["longitude"])
        osm_grid[(int(math.floor(lat / osm_cell)), int(math.floor(lon / osm_cell)))].append(rec)

    rfb_total = 0
    rfb_no_coords = 0
    rfb_out_of_br = 0
    rfb_merged_into_osm = 0
    rfb_added = 0
    precision_counter: Counter = Counter()
    rfb_records: List[Dict[str, str]] = []
    unmapped_rows: List[Dict[str, str]] = []
    seen_cnpjs: Set[str] = set()

    with rfb_geocoded_csv.open("r", encoding="utf-8", newline="") as fh:
        for row in csv.DictReader(fh):
            rfb_total += 1
            cnpj = re.sub(r"\D+", "", row.get("cnpj", ""))
            if len(cnpj) != 14 or cnpj in seen_cnpjs:
                continue
            seen_cnpjs.add(cnpj)

            lat_raw = (row.get("lat") or "").strip()
            lon_raw = (row.get("lon") or "").strip()
            try:
                lat = float(lat_raw)
                lon = float(lon_raw)
                valid_coords = math.isfinite(lat) and math.isfinite(lon)
            except ValueError:
                valid_coords = False
                lat = lon = 0.0

            if not valid_coords:
                rfb_no_coords += 1
                unmapped_rows.append(row)
                continue

            if not (BRAZIL_MIN_LAT <= lat <= BRAZIL_MAX_LAT and BRAZIL_MIN_LON <= lon <= BRAZIL_MAX_LON):
                rfb_out_of_br += 1
                continue

            prec_raw = (row.get("precisao") or "").strip().lower()
            geo_precision = CNEFE_PRECISION_MAP.get(prec_raw, prec_raw.upper() or "IBGE_CNEFE")
            precision_counter[geo_precision] += 1

            nome_fantasia = normalize_pt_title(row.get("nome_fantasia"))
            if nome_fantasia and re.fullmatch(r"[\W_]+", nome_fantasia):
                nome_fantasia = ""
            razao_social = normalize_pt_title(row.get("razao_social"))
            nome = nome_fantasia or razao_social

            uf = (row.get("uf") or "").strip().upper()
            region = UF_INFO[uf][1] if uf in UF_INFO else ""
            municipio = normalize_pt_title(row.get("municipio") or row.get("municipio_encontrado"))
            bairro = normalize_pt_title(row.get("bairro") or row.get("localidade_encontrada"))
            cep = normalize_cep(row.get("cep") or row.get("cep_encontrado"))
            address = build_rfb_address(
                row.get("tipo_logradouro", ""),
                row.get("logradouro", ""),
                row.get("numero", ""),
                row.get("complemento", ""),
                row.get("bairro", ""),
            )

            phone1 = normalize_rfb_phone(row.get("ddd_1", ""), row.get("telefone_1", ""))
            phone2 = normalize_rfb_phone(row.get("ddd_2", ""), row.get("telefone_2", ""))
            phones = [p for p in (phone1, phone2) if p]
            telefone = " / ".join(dict.fromkeys(phones))
            email = normalize_email(row.get("email"))
            rfb_ref = (row.get("rfb_referencia") or "").strip()

            # Verifica correspondência com registro OSM próximo (enriquece em vez de duplicar)
            cx = int(math.floor(lat / osm_cell))
            cy = int(math.floor(lon / osm_cell))
            match_radius = 150.0 if geo_precision in {"ENDERECO_EXATO", "NUMERO_APROXIMADO"} else 350.0
            my_tail = phone_tail(telefone)
            matched_osm = None

            for dx in (-1, 0, 1):
                for dy in (-1, 0, 1):
                    for osm_rec in osm_grid.get((cx + dx, cy + dy), []):
                        if osm_rec["cnpj"]:
                            continue
                        dist = haversine_meters(lat, lon, float(osm_rec["latitude"]), float(osm_rec["longitude"]))
                        if dist > match_radius:
                            continue
                        same_phone = bool(my_tail) and my_tail == phone_tail(osm_rec["telefone"])
                        same_name = names_similar(nome, osm_rec["nome"]) or (razao_social and names_similar(razao_social, osm_rec["nome"]))
                        if same_phone or same_name:
                            matched_osm = osm_rec
                            break
                    if matched_osm is not None:
                        break
                if matched_osm is not None:
                    break

            if matched_osm is not None:
                matched_osm["cnpj"] = cnpj
                if not matched_osm["nome"] and nome:
                    matched_osm["nome"] = nome
                if not matched_osm["endereco"] and address:
                    matched_osm["endereco"] = address
                if not matched_osm["bairro"] and bairro:
                    matched_osm["bairro"] = bairro
                if not matched_osm["municipio"] and municipio:
                    matched_osm["municipio"] = municipio
                if not matched_osm["uf"] and uf:
                    matched_osm["uf"] = uf
                    matched_osm["regiao"] = region
                    matched_osm["uf_origem"] = "RFB_CNPJ"
                if not matched_osm["cep"] and cep:
                    matched_osm["cep"] = cep
                if not matched_osm["telefone"] and telefone:
                    matched_osm["telefone"] = telefone
                if not matched_osm["email"] and email:
                    matched_osm["email"] = email
                matched_osm["fonte"] = f"OpenStreetMap (ODbL) + Receita Federal (CNPJ {rfb_ref})"
                matched_osm["campos_incompletos"] = compute_missing_fields(matched_osm)
                matched_osm["status_verificacao"] = "OSM_RFB_ENRIQUECIDO"
                rfb_merged_into_osm += 1
                continue

            # Novo registro oficial da Receita Federal (CNAE Principal 7500-1/00 — Ativo)
            est_type = classify_rfb_type(nome, razao_social)
            norm_blob = normalize_key(f"{nome} {razao_social}")
            open_24h = bool(re.search(r"\b24\s*(h|hs|hrs|horas)\b", norm_blob))
            emergency = bool(re.search(r"\b(emergencia|pronto socorro|urgencia|plantao)\b", norm_blob))
            wild = bool(re.search(r"\b(silvestres?|fauna silvestre)\b", norm_blob))
            exotic = bool(re.search(r"\b(exoticos?|pets? nao convencionais)\b", norm_blob))
            surgery = bool(re.search(r"\b(cirurgia|cirurgias|centro cirurgico)\b", norm_blob))
            hospitalization = bool(re.search(r"\b(internacao|internamento|uti veterinaria)\b", norm_blob))

            services: List[str] = []
            if open_24h:
                services.append("Atendimento 24 horas")
            if emergency:
                services.append("Emergência")
            if surgery:
                services.append("Cirurgias")
            if hospitalization:
                services.append("Internação")

            specialties: List[str] = []
            if wild:
                specialties.append("Animais silvestres")
            if exotic:
                specialties.append("Animais exóticos")

            rec: Dict[str, str] = {
                "id": str(CNPJ_ID_OFFSET + int(cnpj)),
                "id_interno": f"BV-CNPJ-{cnpj}",
                "osm_id": "",
                "osm_type": "",
                "external_id": f"rfb:cnpj:{cnpj}",
                "cnpj": cnpj,
                "nome": nome,
                "tipo": est_type,
                "tipo_descricao": TYPE_LABELS[est_type],
                "endereco": address,
                "bairro": bairro,
                "municipio": municipio,
                "uf": uf,
                "regiao": region,
                "cep": cep,
                "latitude": f"{lat:.7f}",
                "longitude": f"{lon:.7f}",
                "precisao_geografica": geo_precision,
                "telefone": telefone,
                "email": email,
                "website": "",
                "whatsapp": "",
                "horarios": "",
                "funcionamento_24h": "true" if open_24h else "",
                "atendimento_emergencia": "true" if emergency else "",
                "animais_silvestres": "true" if wild else "",
                "animais_exoticos": "true" if exotic else "",
                "cirurgias": "true" if surgery else "",
                "internacao": "true" if hospitalization else "",
                "especialidades": "; ".join(specialties),
                "servicos": "; ".join(services),
                "crmv": "",
                "fonte": f"Receita Federal (CNPJ {rfb_ref}) + IBGE CNEFE",
                "data_importacao": import_iso,
                "data_atualizacao": import_iso,
                "status_verificacao": "RFB_CNPJ_ATIVO",
                "possivel_duplicidade": "",
                "uf_origem": "RFB_CNPJ",
                "campos_incompletos": "",
            }
            rec["campos_incompletos"] = compute_missing_fields(rec)
            rfb_records.append(rec)
            rfb_added += 1

    all_records = osm_records + rfb_records
    all_records.sort(key=lambda r: (r["uf"] or "ZZ", normalize_key(r["municipio"]), normalize_key(r["nome"]), int(r["id"])))

    possible_dups = flag_possible_geo_duplicates(all_records, radius_m=50.0)
    state_rows, region_rows = build_coverage_rows(all_records)

    # Escreve CSV principal
    est_csv_path = output_dir / "buscavet_estabelecimentos.csv"
    with est_csv_path.open("w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=ESTABLISHMENT_CSV_COLUMNS, extrasaction="ignore")
        writer.writeheader()
        writer.writerows(all_records)

    # Escreve cobertura nacional
    coverage_csv_path = output_dir / "buscavet_cobertura_nacional.csv"
    coverage_cols = list(region_rows[0].keys())
    with coverage_csv_path.open("w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=coverage_cols)
        writer.writeheader()
        writer.writerows(region_rows + state_rows)

    # Escreve auditoria de não-geocodificados (se houver)
    if unmapped_rows:
        unmapped_path = output_dir / "rfb_sem_coordenada_auditoria.csv"
        with unmapped_path.open("w", encoding="utf-8", newline="") as fh:
            writer = csv.DictWriter(fh, fieldnames=list(unmapped_rows[0].keys()))
            writer.writeheader()
            writer.writerows(unmapped_rows)

    # Escreve planilha Excel de 6 abas em modo streaming
    xlsx_path = output_dir / "buscavet_estabelecimentos.xlsx"
    print(f"[Fusão] Gerando planilha Excel (6 abas) com {len(all_records):,} estabelecimentos...")
    write_excel_streaming(xlsx_path, all_records, state_rows, region_rows)

    # Registra log de importação/fusão
    total_sec = time.perf_counter() - t0
    with_phone = sum(1 for r in all_records if r["telefone"] or r["whatsapp"])
    with_hours = sum(1 for r in all_records if r["horarios"])
    total_24h = sum(1 for r in all_records if r["funcionamento_24h"] == "true")
    incomplete_total = sum(1 for r in all_records if r["campos_incompletos"])
    distinct_cities = len({(r["uf"], normalize_key(r["municipio"])) for r in all_records if r["municipio"]})

    log_csv_path = output_dir / "importacao_log.csv"
    fusion_log = {
        "data_importacao_utc": import_iso,
        "arquivo_origem": f"OSM Brasil + RFB CNPJ ({rfb_geocoded_csv.name})",
        "estabelecimentos_osm": len(osm_records),
        "estabelecimentos_rfb_lidos": rfb_total,
        "rfb_enriquecidos_em_osm": rfb_merged_into_osm,
        "rfb_adicionados": rfb_added,
        "rfb_sem_coordenada_excluidos_mapa": rfb_no_coords,
        "rfb_fora_brasil": rfb_out_of_br,
        "total_nacional_consolidado": len(all_records),
        "possiveis_duplicidades_geo_sinalizadas": possible_dups,
        "com_telefone": with_phone,
        "com_horarios": with_hours,
        "identificados_24h": total_24h,
        "informacoes_incompletas": incomplete_total,
        "municipios_distintos_com_registros": distinct_cities,
        "tempo_fusao_segundos": f"{total_sec:.2f}",
        "licenca": "OpenStreetMap ODbL 1.0 + Dados Abertos Receita Federal do Brasil + IBGE CNEFE 2022",
    }
    with log_csv_path.open("w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=list(fusion_log.keys()))
        writer.writeheader()
        writer.writerow(fusion_log)

    print("\n=========== RESUMO DA BASE NACIONAL CONSOLIDADA BUSCAVET ===========")
    print(f"Total consolidado com coordenadas válidas: {len(all_records):,}")
    print(f"  - Origem OpenStreetMap (exato): {len(osm_records):,} (dos quais {rfb_merged_into_osm:,} enriquecidos com CNPJ/dados RFB)")
    print(f"  - Origem Receita Federal CNPJ (novos): {rfb_added:,}")
    print(f"  - RFB sem coordenada CNEFE (não inventados, salvos em auditoria): {rfb_no_coords:,}")
    print(f"  - Possíveis duplicidades geográficas sinalizadas (<=50m, mantidas): {possible_dups:,}")
    print(f"  - Com telefone/WhatsApp: {with_phone:,} | Com horários: {with_hours:,} | 24h: {total_24h:,}")
    print(f"  - Registros com informações incompletas: {incomplete_total:,}")
    print(f"  - Municípios distintos com registros: {distinct_cities:,}")
    print(f"  - Tempo de fusão e escrita CSV+Excel: {total_sec:.1f}s")
    print("\nPrecisão geográfica dos registros RFB (IBGE CNEFE):")
    for k, v in precision_counter.most_common():
        print(f"  - {k}: {v:,}")
    print("\nPor região:")
    for rrow in region_rows:
        print(f"  - {rrow['nome_uf']}: {rrow['total_estabelecimentos']:,} (OSM={rrow['origem_osm']:,} | RFB={rrow['origem_receita_cnpj']:,} | municípios={rrow['municipios_com_registros']:,})")
    print("\nPor estado (26 UFs + DF):")
    for srow in state_rows:
        print(f"  - {srow['uf']} ({srow['nome_uf']}): {srow['total_estabelecimentos']:,} | mun={srow['municipios_com_registros']:,} | tel={srow['com_telefone']:,} | hor={srow['com_horarios']:,} | 24h={srow['identificados_24h']:,}")

    city_counter = Counter((r["municipio"], r["uf"]) for r in all_records if r["municipio"])
    print("\nTop 25 municípios por quantidade de registros:")
    for (city, uf), qty in city_counter.most_common(25):
        print(f"  - {city}/{uf}: {qty:,}")
    print("====================================================================\n")


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Funde OSM Brasil + Receita Federal CNPJ geocodificado na base nacional BuscaVet.")
    parser.add_argument("--osm-csv", type=Path, default=repo_root / "data" / "raw" / "osm_veterinary_base.csv")
    parser.add_argument("--rfb-geocoded", type=Path, default=repo_root / "data" / "raw" / "rfb" / "rfb_veterinary_geocoded.csv")
    parser.add_argument("--output-dir", type=Path, default=repo_root / "data" / "national")
    args = parser.parse_args()

    # Se osm_veterinary_base.csv ainda não foi copiado, faz backup limpo do OSM atual antes de sobrescrever
    if not args.osm_csv.exists():
        current_national = args.output_dir / "buscavet_estabelecimentos.csv"
        if current_national.exists():
            args.osm_csv.parent.mkdir(parents=True, exist_ok=True)
            args.osm_csv.write_bytes(current_national.read_bytes())

    run_fusion(args.osm_csv, args.rfb_geocoded, args.output_dir)
    return 0


if __name__ == "__main__":
    sys.exit(main())
