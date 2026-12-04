#!/usr/bin/env python3
"""
BuscaVet — Extrator Nacional de Estabelecimentos Veterinários do OpenStreetMap Brasil.

Processa o extrato completo Geofabrik Brasil (brazil-latest.osm.pbf) com PyOsmium
em 3 passagens de baixo consumo de memória (nodes, ways e relations), gerando:
  - data/national/buscavet_estabelecimentos.csv
  - data/national/buscavet_estabelecimentos.xlsx  (6 abas padronizadas)
  - data/national/buscavet_raw_tags.csv
  - data/national/buscavet_cobertura_nacional.csv
  - data/national/importacao_log.csv

Licença dos dados de origem: OpenStreetMap © contribuidores do OpenStreetMap (ODbL 1.0).
Nunca inventa campos ausentes: valores inexistentes permanecem vazios/nulos.
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import json
import math
import os
import re
import sys
import time
import unicodedata
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Set, Tuple

import openpyxl
from openpyxl.styles import Alignment, Font, PatternFill
from openpyxl.utils import get_column_letter
import osmium


# ---------------------------------------------------------------------------
# Constantes geográficas e administrativas do Brasil (IBGE)
# ---------------------------------------------------------------------------

BRAZIL_MIN_LAT = -34.0
BRAZIL_MAX_LAT = 5.5
BRAZIL_MIN_LON = -74.5
BRAZIL_MAX_LON = -34.0

IBGE_CODE_TO_UF: Dict[str, str] = {
    "11": "RO", "12": "AC", "13": "AM", "14": "RR", "15": "PA", "16": "AP", "17": "TO",
    "21": "MA", "22": "PI", "23": "CE", "24": "RN", "25": "PB", "26": "PE", "27": "AL",
    "28": "SE", "29": "BA",
    "31": "MG", "32": "ES", "33": "RJ", "35": "SP",
    "41": "PR", "42": "SC", "43": "RS",
    "50": "MS", "51": "MT", "52": "GO", "53": "DF",
}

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

ALL_UFS_ORDERED: List[str] = sorted(UF_INFO.keys())
ALL_REGIONS_ORDERED: List[str] = ["Norte", "Nordeste", "Centro-Oeste", "Sudeste", "Sul"]

TYPE_LABELS: Dict[str, str] = {
    "CLINIC": "Clínica veterinária",
    "HOSPITAL": "Hospital veterinário",
    "OFFICE": "Consultório veterinário",
    "PET_SHOP_VET": "Pet shop com veterinário",
    "EMERGENCY_CENTER": "Pronto-socorro veterinário",
    "OTHER": "Estabelecimento veterinário",
}

DATA_SOURCE_LABEL = "OpenStreetMap (Geofabrik Brasil — ODbL)"

OSM_TYPE_OFFSETS: Dict[str, int] = {
    "node": 100_000_000_000_000,
    "way": 200_000_000_000_000,
    "relation": 300_000_000_000_000,
}

OSM_TYPE_PREFIX: Dict[str, str] = {
    "node": "N",
    "way": "W",
    "relation": "R",
}

SPECIALTY_LABELS: Dict[str, str] = {
    "dermatology": "Dermatologia veterinária",
    "cardiology": "Cardiologia veterinária",
    "orthopaedics": "Ortopedia veterinária",
    "orthopedics": "Ortopedia veterinária",
    "ophthalmology": "Oftalmologia veterinária",
    "oncology": "Oncologia veterinária",
    "neurology": "Neurologia veterinária",
    "dentistry": "Odontologia veterinária",
    "cats": "Medicina felina",
    "feline": "Medicina felina",
    "dogs": "Cães",
    "birds": "Aves",
    "avian": "Aves",
    "reptiles": "Répteis",
    "equine": "Equinos",
    "horses": "Equinos",
    "livestock": "Grandes animais",
    "farm": "Animais de produção",
    "small_animals": "Pequenos animais",
    "exotic": "Animais exóticos",
    "wildlife": "Animais silvestres",
    "wild": "Animais silvestres",
    "surgery": "Cirurgia veterinária",
    "emergency": "Emergência veterinária",
    "ultrasound": "Ultrassonografia",
    "radiology": "Radiologia",
    "acupuncture": "Acupuntura veterinária",
    "physiotherapy": "Fisioterapia veterinária",
}

LOWERCASE_PT_WORDS = {"da", "das", "de", "do", "dos", "e", "em", "na", "nas", "no", "nos", "com", "para", "por"}
PRESERVE_UPPER_WORDS = {"vet", "pet", "24h", "sp", "rj", "mg", "rs", "pr", "sc", "ba", "pe", "ce", "pa", "am", "df", "go", "uf", "crmv", "uti", "usp", "ufpa", "ufmg", "ufrj", "unesp", "unicamp"}

TRUTHY_VALUES = {"yes", "true", "1", "only", "designated", "24/7", "sim"}
FALSY_VALUES = {"no", "false", "0", "none", "nao", "não"}


# ---------------------------------------------------------------------------
# Utilitários de normalização de texto, UF, telefone, CEP, URL, CRMV
# ---------------------------------------------------------------------------

def strip_accents(value: str) -> str:
    nfkd = unicodedata.normalize("NFKD", value)
    return "".join(ch for ch in nfkd if not unicodedata.combining(ch))


def normalize_key(value: Optional[str]) -> str:
    if not value:
        return ""
    cleaned = strip_accents(value).lower()
    cleaned = re.sub(r"[^a-z0-9]+", " ", cleaned).strip()
    return cleaned


def clean_whitespace(value: Optional[str]) -> str:
    if not value:
        return ""
    return re.sub(r"\s+", " ", value).strip()


def normalize_name(raw: Optional[str]) -> str:
    cleaned = clean_whitespace(raw)
    if not cleaned:
        return ""
    # Só altera capitalização se estiver TUDO EM MAIÚSCULAS ou tudo em minúsculas
    letters = [ch for ch in cleaned if ch.isalpha()]
    if letters and (all(ch.isupper() for ch in letters) or all(ch.islower() for ch in letters)):
        tokens = cleaned.split(" ")
        formatted = []
        for idx, token in enumerate(tokens):
            low = token.lower()
            if idx > 0 and low in LOWERCASE_PT_WORDS:
                formatted.append(low)
            elif low in PRESERVE_UPPER_WORDS and len(low) <= 6:
                formatted.append(low.upper())
            else:
                formatted.append(token[:1].upper() + token[1:].lower())
        return " ".join(formatted)
    return cleaned


def normalize_municipality(raw: Optional[str]) -> str:
    cleaned = clean_whitespace(raw)
    if not cleaned:
        return ""
    # Remove sufixo redundante " - SP", "/RJ", ", MG"
    cleaned = re.sub(r"\s*[-/,]\s*([A-Za-z]{2})\s*$", "", cleaned).strip()
    # Normaliza maiúsculas/minúsculas quando todo em caixa alta ou baixa
    return normalize_name(cleaned)


def build_state_lookup() -> Dict[str, str]:
    lookup: Dict[str, str] = {}
    for uf, (full_name, _) in UF_INFO.items():
        lookup[uf.lower()] = uf
        lookup[f"br-{uf.lower()}"] = uf
        lookup[normalize_key(full_name)] = uf
    return lookup


STATE_LOOKUP = build_state_lookup()


def normalize_uf(raw: Optional[str]) -> str:
    if not raw:
        return ""
    cleaned = clean_whitespace(raw)
    if not cleaned:
        return ""
    key = normalize_key(cleaned)
    if key in STATE_LOOKUP:
        return STATE_LOOKUP[key]
    if cleaned.lower() in STATE_LOOKUP:
        return STATE_LOOKUP[cleaned.lower()]
    # Verifica padrões como "BR-SP" ou "São Paulo - SP"
    m = re.search(r"\b([A-Z]{2})\b", cleaned.upper())
    if m and m.group(1) in UF_INFO:
        return m.group(1)
    return ""


def normalize_phone(raw: Optional[str]) -> str:
    if not raw:
        return ""
    # Se houver múltiplos telefones separados por ; ou /, normaliza cada um
    parts = [p.strip() for p in re.split(r"[;/|]", raw) if p.strip()]
    normalized_parts: List[str] = []
    for part in parts:
        # Extrai URL wa.me se vier no campo de telefone
        digits = re.sub(r"\D+", "", part)
        if not digits:
            continue
        if len(digits) < 8 or len(digits) > 15:
            # Preserva texto limpo apenas se parecer número válido curto (ex: 0800)
            continue
        if digits.startswith("0055"):
            digits = digits[2:]
        if digits.startswith("0") and len(digits) in (11, 12) and not digits.startswith("0800"):
            digits = digits[1:]

        formatted = format_br_digits(digits)
        if formatted and formatted not in normalized_parts:
            normalized_parts.append(formatted)
    return " / ".join(normalized_parts)


def format_br_digits(digits: str) -> str:
    if digits.startswith("0800") and len(digits) >= 10:
        return f"{digits[:4]} {digits[4:7]} {digits[7:]}"
    if digits.startswith("55") and len(digits) == 13:
        ddd, num = digits[2:4], digits[4:]
        return f"+55 ({ddd}) {num[:5]}-{num[5:]}"
    if digits.startswith("55") and len(digits) == 12:
        ddd, num = digits[2:4], digits[4:]
        return f"+55 ({ddd}) {num[:4]}-{num[4:]}"
    if len(digits) == 11:
        ddd, num = digits[:2], digits[2:]
        return f"+55 ({ddd}) {num[:5]}-{num[5:]}"
    if len(digits) == 10:
        ddd, num = digits[:2], digits[2:]
        return f"+55 ({ddd}) {num[:4]}-{num[4:]}"
    if len(digits) == 9:
        return f"{digits[:5]}-{digits[5:]}"
    if len(digits) == 8:
        return f"{digits[:4]}-{digits[4:]}"
    return f"+{digits}"


def normalize_whatsapp(raw: Optional[str]) -> str:
    if not raw:
        return ""
    cleaned = clean_whitespace(raw)
    if not cleaned:
        return ""
    m = re.search(r"(?:wa\.me/|api\.whatsapp\.com/send\?phone=)(\+?\d{8,15})", cleaned, re.IGNORECASE)
    if m:
        return normalize_phone(m.group(1))
    return normalize_phone(cleaned)


def normalize_website(raw: Optional[str]) -> str:
    cleaned = clean_whitespace(raw)
    if not cleaned:
        return ""
    if cleaned.startswith(("http://", "https://")):
        return cleaned
    if re.match(r"^[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}(/.*)?$", cleaned):
        return f"https://{cleaned}"
    return cleaned


def normalize_email(raw: Optional[str]) -> str:
    cleaned = clean_whitespace(raw)
    if not cleaned:
        return ""
    cleaned = cleaned.replace("mailto:", "").strip().lower()
    if "@" in cleaned and "." in cleaned.split("@")[-1]:
        return cleaned
    return ""


def normalize_cep(raw: Optional[str]) -> str:
    if not raw:
        return ""
    digits = re.sub(r"\D+", "", raw)
    if len(digits) == 8:
        return f"{digits[:5]}-{digits[5:]}"
    return ""


def extract_crmv(tags: Dict[str, str]) -> str:
    for key in ("crmv", "ref:crmv", "ref:CRMV", "veterinary:crmv", "operator:crmv"):
        val = clean_whitespace(tags.get(key))
        if val:
            return val.upper()
    for key in ("description", "note", "operator"):
        val = tags.get(key, "")
        m = re.search(r"\bCRMV[\s:-]*([A-Z]{2})?[\s:-]*(\d{3,6})\b", val, re.IGNORECASE)
        if m:
            uf = f"-{m.group(1).upper()}" if m.group(1) else ""
            return f"CRMV{uf} {m.group(2)}"
    return ""


# ---------------------------------------------------------------------------
# Polígonos IBGE das 27 UFs (fallback transparente quando addr:state ausente)
# ---------------------------------------------------------------------------

@dataclass
class StatePolygonIndex:
    """Índice leve de polígonos das 27 UFs do IBGE (ray-casting + bounding box)."""
    # lista de (uf, min_lon, min_lat, max_lon, max_lat, polygons)
    # onde cada polygon = lista de rings (primeiro = exterior, demais = furos)
    states: List[Tuple[str, float, float, float, float, List[List[List[Tuple[float, float]]]]]] = field(default_factory=list)

    @classmethod
    def load(cls, geojson_path: Path) -> "StatePolygonIndex":
        index = cls()
        if not geojson_path.exists():
            return index
        with geojson_path.open("r", encoding="utf-8") as fh:
            data = json.load(fh)
        for feature in data.get("features", []):
            props = feature.get("properties") or {}
            codarea = str(props.get("codarea") or "").strip()
            uf = IBGE_CODE_TO_UF.get(codarea)
            if not uf:
                continue
            geom = feature.get("geometry") or {}
            gtype = geom.get("type")
            coords = geom.get("coordinates") or []
            polygons: List[List[List[Tuple[float, float]]]] = []
            if gtype == "Polygon":
                polygons = [[[(float(pt[0]), float(pt[1])) for pt in ring] for ring in coords]]
            elif gtype == "MultiPolygon":
                for poly in coords:
                    polygons.append([[(float(pt[0]), float(pt[1])) for pt in ring] for ring in poly])
            if not polygons:
                continue
            min_lon = min(pt[0] for poly in polygons for ring in poly for pt in ring)
            max_lon = max(pt[0] for poly in polygons for ring in poly for pt in ring)
            min_lat = min(pt[1] for poly in polygons for ring in poly for pt in ring)
            max_lat = max(pt[1] for poly in polygons for ring in poly for pt in ring)
            index.states.append((uf, min_lon, min_lat, max_lon, max_lat, polygons))
        return index

    @staticmethod
    def _point_in_ring(lon: float, lat: float, ring: Sequence[Tuple[float, float]]) -> bool:
        inside = False
        n = len(ring)
        if n < 3:
            return False
        x1, y1 = ring[-1]
        for x2, y2 in ring:
            if (y1 > lat) != (y2 > lat):
                x_intersect = (x2 - x1) * (lat - y1) / (y2 - y1) + x1
                if lon < x_intersect:
                    inside = not inside
            x1, y1 = x2, y2
        return inside

    def lookup_uf(self, lat: float, lon: float) -> str:
        # 1) Teste exato ponto-em-polígono
        for uf, min_lon, min_lat, max_lon, max_lat, polygons in self.states:
            if lon < min_lon or lon > max_lon or lat < min_lat or lat > max_lat:
                continue
            for poly in polygons:
                if not poly:
                    continue
                if self._point_in_ring(lon, lat, poly[0]):
                    in_hole = any(self._point_in_ring(lon, lat, hole) for hole in poly[1:])
                    if not in_hole:
                        return uf
        # 2) Pequena tolerância costeira/fronteiriça (~0.08 grau ~ 8 km) para pontos em ilhas/costa simplificada
        best_uf = ""
        best_dist_sq = 0.08 * 0.08
        for uf, min_lon, min_lat, max_lon, max_lat, polygons in self.states:
            if lon < min_lon - 0.1 or lon > max_lon + 0.1 or lat < min_lat - 0.1 or lat > max_lat + 0.1:
                continue
            for poly in polygons:
                for pt_lon, pt_lat in poly[0]:
                    d_sq = (lon - pt_lon) ** 2 + (lat - pt_lat) ** 2
                    if d_sq < best_dist_sq:
                        best_dist_sq = d_sq
                        best_uf = uf
        return best_uf


# ---------------------------------------------------------------------------
# Regras de seleção, classificação e atributos veterinários
# ---------------------------------------------------------------------------

def is_veterinary_establishment(tags: Dict[str, str]) -> bool:
    """
    Seleciona apenas estabelecimentos com indicação veterinária explícita.
    Exclui pet shops comuns sem atendimento veterinário explícito.
    """
    if not tags:
        return False

    amenity = tags.get("amenity", "").strip().lower()
    healthcare = tags.get("healthcare", "").strip().lower()
    shop = tags.get("shop", "").strip().lower()
    office = tags.get("office", "").strip().lower()
    craft = tags.get("craft", "").strip().lower()
    veterinary_tag = tags.get("veterinary", "").strip().lower()
    service_vet = tags.get("service:veterinary", "").strip().lower()
    healthcare_spec = tags.get("healthcare:speciality", "").strip().lower()
    vet_clinic_tag = tags.get("veterinary:clinic", "").strip().lower()

    # Rejeita explicitamente se veterinary=no (exceto se amenity=veterinary estiver errado — raríssimo)
    if veterinary_tag in FALSY_VALUES and amenity != "veterinary" and healthcare != "veterinary":
        return False

    # 1) Classificações primárias diretas
    if amenity == "veterinary" or healthcare == "veterinary":
        return True
    if office == "veterinary" or craft == "veterinary":
        return True

    # 2) Classificações complementares com indicação veterinária explícita em tags
    if veterinary_tag and veterinary_tag not in FALSY_VALUES:
        # Ex: veterinary=yes, veterinary=clinic, veterinary=hospital, veterinary=emergency
        return True
    if service_vet in TRUTHY_VALUES or vet_clinic_tag in TRUTHY_VALUES:
        return True
    if "veterinary" in healthcare_spec:
        return True

    # 3) Healthcare clínica/hospital com indicação veterinária explícita no nome/descrição
    if healthcare in {"clinic", "hospital", "centre", "doctor", "laboratory"}:
        text = normalize_key(f"{tags.get('name', '')} {tags.get('description', '')}")
        if re.search(r"\b(veterinari[ao]s?|hospvet|clinivet|pet\s+vet|medvet|clinic[ao]\s+vet)\b", text):
            return True

    # 4) Pet shop: SOMENTE com indicação veterinária explícita em tags (nunca pet shop comum!)
    if shop in {"pet", "pet_grooming"}:
        # As tags explícitas já foram verificadas acima (veterinary=*, service:veterinary=yes).
        # Verifica ainda tags como emergency:veterinary=yes ou medical=veterinary.
        if tags.get("medical", "").strip().lower() == "veterinary":
            return True
        if tags.get("emergency:veterinary", "").strip().lower() in TRUTHY_VALUES:
            return True
        return False

    return False


def classify_type(tags: Dict[str, str], name: str, open_24h: bool, emergency: bool) -> str:
    amenity = tags.get("amenity", "").strip().lower()
    healthcare = tags.get("healthcare", "").strip().lower()
    shop = tags.get("shop", "").strip().lower()
    vet_tag = tags.get("veterinary", "").strip().lower()
    norm_name = normalize_key(name)

    if "hospital" in norm_name or healthcare == "hospital" or vet_tag == "hospital":
        return "HOSPITAL"
    if (
        "pronto socorro" in norm_name
        or "pronto-socorro" in name.lower()
        or "emergencia" in norm_name
        or "urgencia" in norm_name
        or vet_tag == "emergency"
        or (emergency and open_24h and "clinica" not in norm_name and "consultorio" not in norm_name)
    ):
        return "EMERGENCY_CENTER"
    if "consultorio" in norm_name or tags.get("office", "").strip().lower() == "veterinary":
        return "OFFICE"
    if shop in {"pet", "pet_grooming"} and amenity != "veterinary" and "clinica" not in norm_name and "hospital" not in norm_name:
        return "PET_SHOP_VET"
    if "clinica" in norm_name or amenity == "veterinary" or healthcare == "veterinary" or vet_tag == "clinic":
        return "CLINIC"
    return "OTHER"


def is_tag_truthy(tags: Dict[str, str], *keys: str) -> bool:
    for key in keys:
        val = tags.get(key, "").strip().lower()
        if val in TRUTHY_VALUES:
            return True
    return False


def detect_24h(tags: Dict[str, str], name: str) -> bool:
    hours = tags.get("opening_hours", "").strip().lower()
    if hours in {"24/7", "mo-su 00:00-24:00", "00:00-24:00"} or "24/7" in hours:
        return True
    if is_tag_truthy(tags, "24h", "open_24h", "service:24h"):
        return True
    norm_text = normalize_key(f"{name} {tags.get('description', '')}")
    if re.search(r"\b24\s*(h|hs|hrs|horas)\b", norm_text):
        return True
    return False


def detect_emergency(tags: Dict[str, str], name: str, open_24h: bool) -> bool:
    if is_tag_truthy(tags, "emergency", "emergency:veterinary", "veterinary:emergency", "service:emergency"):
        return True
    if tags.get("veterinary", "").strip().lower() == "emergency":
        return True
    norm_text = normalize_key(f"{name} {tags.get('description', '')} {tags.get('healthcare:speciality', '')}")
    if re.search(r"\b(emergencia|pronto socorro|urgencia|plantao)\b", norm_text):
        return True
    return False


def detect_wild(tags: Dict[str, str]) -> bool:
    if is_tag_truthy(tags, "veterinary:wild_animals", "veterinary:wildlife", "wild_animals", "animals:wild"):
        return True
    blob = normalize_key(
        " ".join([
            tags.get("name", ""),
            tags.get("description", ""),
            tags.get("veterinary", ""),
            tags.get("veterinary:speciality", ""),
            tags.get("healthcare:speciality", ""),
            tags.get("animals", ""),
        ])
    )
    return bool(re.search(r"\b(silvestres?|wild|wildlife|fauna silvestre)\b", blob))


def detect_exotic(tags: Dict[str, str]) -> bool:
    if is_tag_truthy(tags, "veterinary:exotic_animals", "veterinary:exotic", "exotic_animals", "animals:exotic"):
        return True
    blob = normalize_key(
        " ".join([
            tags.get("name", ""),
            tags.get("description", ""),
            tags.get("veterinary", ""),
            tags.get("veterinary:speciality", ""),
            tags.get("healthcare:speciality", ""),
            tags.get("animals", ""),
        ])
    )
    return bool(re.search(r"\b(exoticos?|exotic|pets? nao convencionais)\b", blob))


def detect_surgery(tags: Dict[str, str]) -> bool:
    if is_tag_truthy(tags, "veterinary:surgery", "surgery", "service:surgery"):
        return True
    blob = normalize_key(
        " ".join([
            tags.get("name", ""),
            tags.get("description", ""),
            tags.get("veterinary:speciality", ""),
            tags.get("healthcare:speciality", ""),
            tags.get("services", ""),
        ])
    )
    return bool(re.search(r"\b(cirurgia|cirurgias|centro cirurgico|surgery|castracao)\b", blob))


def detect_hospitalization(tags: Dict[str, str]) -> bool:
    if is_tag_truthy(tags, "veterinary:hospitalization", "hospitalization", "inpatient", "service:hospitalization"):
        return True
    blob = normalize_key(
        " ".join([
            tags.get("name", ""),
            tags.get("description", ""),
            tags.get("services", ""),
        ])
    )
    return bool(re.search(r"\b(internacao|internamento|uti veterinaria|inpatient)\b", blob))


def extract_specialties(tags: Dict[str, str], wild: bool, exotic: bool) -> List[str]:
    found: List[str] = []
    raw_fields = [
        tags.get("veterinary:speciality", ""),
        tags.get("healthcare:speciality", ""),
        tags.get("speciality", ""),
        tags.get("specialty", ""),
    ]
    for field_val in raw_fields:
        for token in re.split(r"[;,|]", field_val):
            cleaned = clean_whitespace(token)
            if not cleaned:
                continue
            mapped = SPECIALTY_LABELS.get(cleaned.lower(), normalize_name(cleaned.replace("_", " ")))
            if mapped and mapped not in found:
                found.append(mapped)
    if wild and "Animais silvestres" not in found:
        found.append("Animais silvestres")
    if exotic and "Animais exóticos" not in found:
        found.append("Animais exóticos")
    return found


def extract_services(
    tags: Dict[str, str],
    open_24h: bool,
    emergency: bool,
    surgery: bool,
    hospitalization: bool,
) -> List[str]:
    services: List[str] = []

    def add(label: str) -> None:
        if label and label not in services:
            services.append(label)

    if open_24h:
        add("Atendimento 24 horas")
    if emergency:
        add("Emergência")
    if surgery:
        add("Cirurgias")
    if hospitalization:
        add("Internação")

    if is_tag_truthy(tags, "grooming", "service:grooming", "pet_grooming"):
        add("Banho e tosa")
    if is_tag_truthy(tags, "vaccination", "service:vaccination", "veterinary:vaccination"):
        add("Vacinação")
    if is_tag_truthy(tags, "laboratory", "service:laboratory", "veterinary:laboratory"):
        add("Exames laboratoriais")
    if is_tag_truthy(tags, "xray", "x_ray", "radiology", "veterinary:xray"):
        add("Raio-X")
    if is_tag_truthy(tags, "ultrasound", "veterinary:ultrasound"):
        add("Ultrassonografia")
    if is_tag_truthy(tags, "pharmacy", "dispensing"):
        add("Farmácia veterinária")
    if is_tag_truthy(tags, "boarding", "pet_boarding", "hotel"):
        add("Hospedagem pet")

    raw_services = tags.get("services", "")
    for token in re.split(r"[;,|]", raw_services):
        cleaned = normalize_name(token.replace("_", " "))
        if cleaned:
            add(cleaned)

    return services


def build_address(tags: Dict[str, str]) -> Tuple[str, str, str, str]:
    """Retorna (endereco, bairro, municipio, cep) sem inventar campos ausentes."""
    street = clean_whitespace(tags.get("addr:street") or tags.get("addr:place"))
    number = clean_whitespace(tags.get("addr:housenumber"))
    complement = clean_whitespace(tags.get("addr:unit") or tags.get("addr:floor"))
    neighborhood = normalize_name(tags.get("addr:suburb") or tags.get("addr:neighbourhood") or tags.get("addr:quarter"))
    city = normalize_municipality(tags.get("addr:city") or tags.get("addr:municipality") or tags.get("addr:town"))
    cep = normalize_cep(tags.get("addr:postcode"))

    full_tag = clean_whitespace(tags.get("addr:full"))
    if street:
        parts = [street]
        if number:
            parts[0] = f"{street}, {number}"
        if complement:
            parts.append(complement)
        if neighborhood:
            parts.append(neighborhood)
        address = " - ".join(parts)
    elif full_tag:
        address = full_tag
    else:
        address = ""

    return address, neighborhood, city, cep


# ---------------------------------------------------------------------------
# 3 passagens PyOsmium com filtros C++ nativos (baixo consumo de RAM, alta velocidade)
# ---------------------------------------------------------------------------

@dataclass
class RawOsmObject:
    osm_type: str  # "node", "way", "relation"
    osm_id: int
    tags: Dict[str, str]
    timestamp: str
    lat: Optional[float] = None
    lon: Optional[float] = None
    node_refs: List[int] = field(default_factory=list)
    member_nodes: List[int] = field(default_factory=list)
    member_ways: List[int] = field(default_factory=list)


def extract_timestamp(obj) -> str:
    ts = getattr(obj, "timestamp", None)
    if ts is None:
        return ""
    if isinstance(ts, dt.datetime):
        return ts.astimezone(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    return str(ts)


def pass1_match_veterinary(pbf_path: Path) -> Tuple[List[RawOsmObject], Set[int], Set[int], int]:
    """
    Passagem 1 (C++ KeyFilter + EmptyTagFilter):
    Filtra em C++ apenas objetos com tags candidatas (nodes, ways e relations),
    reduzindo em >99% o tráfego para Python.
    """
    matched: List[RawOsmObject] = []
    needed_node_ids: Set[int] = set()
    needed_way_ids: Set[int] = set()
    tagged_candidates = 0

    fp = (
        osmium.FileProcessor(str(pbf_path))
        .with_filter(osmium.filter.EmptyTagFilter())
        .with_filter(
            osmium.filter.KeyFilter(
                "amenity",
                "healthcare",
                "veterinary",
                "service:veterinary",
                "veterinary:clinic",
                "healthcare:speciality",
                "office",
                "craft",
                "shop",
            )
        )
    )

    for obj in fp:
        tagged_candidates += 1
        tags = {tag.k: tag.v for tag in obj.tags}
        if not is_veterinary_establishment(tags):
            continue

        if obj.is_node():
            if not obj.location.valid():
                continue
            matched.append(
                RawOsmObject(
                    osm_type="node",
                    osm_id=int(obj.id),
                    tags=tags,
                    timestamp=extract_timestamp(obj),
                    lat=float(obj.location.lat),
                    lon=float(obj.location.lon),
                )
            )
        elif obj.is_way():
            refs = [int(nd.ref) for nd in obj.nodes]
            if not refs:
                continue
            needed_node_ids.update(refs)
            matched.append(
                RawOsmObject(
                    osm_type="way",
                    osm_id=int(obj.id),
                    tags=tags,
                    timestamp=extract_timestamp(obj),
                    node_refs=refs,
                )
            )
        elif obj.is_relation():
            m_nodes: List[int] = []
            m_ways: List[int] = []
            for member in obj.members:
                if member.type == "n":
                    m_nodes.append(int(member.ref))
                    needed_node_ids.add(int(member.ref))
                elif member.type == "w":
                    m_ways.append(int(member.ref))
                    needed_way_ids.add(int(member.ref))
            if not m_nodes and not m_ways:
                continue
            matched.append(
                RawOsmObject(
                    osm_type="relation",
                    osm_id=int(obj.id),
                    tags=tags,
                    timestamp=extract_timestamp(obj),
                    member_nodes=m_nodes,
                    member_ways=m_ways,
                )
            )

    return matched, needed_node_ids, needed_way_ids, tagged_candidates


def pass2_resolve_relation_ways(pbf_path: Path, needed_way_ids: Set[int]) -> Tuple[Dict[int, List[int]], Set[int]]:
    """Passagem 2 (C++ EntityFilter + IdFilter): resolve node_refs dos ways das relations."""
    way_to_nodes: Dict[int, List[int]] = {}
    extra_node_ids: Set[int] = set()
    if not needed_way_ids:
        return way_to_nodes, extra_node_ids

    fp = (
        osmium.FileProcessor(str(pbf_path))
        .with_filter(osmium.filter.EntityFilter(osmium.osm.WAY))
        .with_filter(osmium.filter.IdFilter(needed_way_ids))
    )
    for w in fp:
        refs = [int(nd.ref) for nd in w.nodes]
        way_to_nodes[int(w.id)] = refs
        extra_node_ids.update(refs)
    return way_to_nodes, extra_node_ids


def pass3_resolve_node_coords(pbf_path: Path, needed_node_ids: Set[int]) -> Dict[int, Tuple[float, float]]:
    """Passagem 3 (C++ EntityFilter + IdFilter): captura coordenadas somente dos nós necessários."""
    coords: Dict[int, Tuple[float, float]] = {}
    if not needed_node_ids:
        return coords

    fp = (
        osmium.FileProcessor(str(pbf_path))
        .with_filter(osmium.filter.EntityFilter(osmium.osm.NODE))
        .with_filter(osmium.filter.IdFilter(needed_node_ids))
    )
    for n in fp:
        if n.location.valid():
            coords[int(n.id)] = (float(n.location.lat), float(n.location.lon))
    return coords


def compute_centroid(node_ids: Iterable[int], coords: Dict[int, Tuple[float, float]]) -> Optional[Tuple[float, float]]:
    pts = [coords[nid] for nid in node_ids if nid in coords]
    if not pts:
        return None
    # Remove ponto final repetido em polígonos fechados
    if len(pts) > 1 and pts[0] == pts[-1]:
        pts = pts[:-1]
    lat = sum(p[0] for p in pts) / len(pts)
    lon = sum(p[1] for p in pts) / len(pts)
    return lat, lon


# ---------------------------------------------------------------------------
# Deduplicação geográfica (sinaliza sem remover clínicas distintas próximas)
# ---------------------------------------------------------------------------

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
    stop = {"clinica", "veterinaria", "hospital", "veterinario", "consultorio", "pet", "shop", "centro", "de", "da", "do", "e"}
    ta = {t for t in na.split() if t not in stop and len(t) > 1}
    tb = {t for t in nb.split() if t not in stop and len(t) > 1}
    if not ta or not tb:
        return False
    overlap = len(ta & tb) / max(len(ta), len(tb))
    return overlap >= 0.7


def flag_possible_geo_duplicates(records: List[Dict[str, str]], radius_m: float = 80.0) -> int:
    """
    Identifica possíveis duplicidades geográficas (ex.: node + building way do mesmo local)
    usando grade espacial ~0.002° (~220m). NUNCA remove estabelecimentos distintos próximos;
    apenas sinaliza na coluna `possivel_duplicidade` para auditoria.
    """
    cell_size = 0.002
    grid: Dict[Tuple[int, int], List[int]] = defaultdict(list)
    for idx, rec in enumerate(records):
        lat = float(rec["latitude"])
        lon = float(rec["longitude"])
        cell = (int(math.floor(lat / cell_size)), int(math.floor(lon / cell_size)))
        grid[cell].append(idx)

    flagged = 0
    for idx, rec in enumerate(records):
        lat = float(rec["latitude"])
        lon = float(rec["longitude"])
        cx = int(math.floor(lat / cell_size))
        cy = int(math.floor(lon / cell_size))
        candidates: List[str] = []
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                for other_idx in grid.get((cx + dx, cy + dy), []):
                    if other_idx == idx:
                        continue
                    other = records[other_idx]
                    dist = haversine_meters(lat, lon, float(other["latitude"]), float(other["longitude"]))
                    if dist <= radius_m:
                        same_phone = bool(rec["telefone"]) and rec["telefone"] == other["telefone"]
                        if same_phone or names_similar(rec["nome"], other["nome"]):
                            candidates.append(f"{other['id_interno']} ({int(round(dist))}m)")
        if candidates:
            rec["possivel_duplicidade"] = "; ".join(sorted(set(candidates)))
            if rec["status_verificacao"] != "POSSIVEL_DUPLICIDADE":
                rec["status_verificacao"] = "POSSIVEL_DUPLICIDADE"
            flagged += 1
    return flagged


# ---------------------------------------------------------------------------
# Geração dos arquivos CSV e Excel (6 abas)
# ---------------------------------------------------------------------------

ESTABLISHMENT_CSV_COLUMNS = [
    "id",
    "id_interno",
    "osm_id",
    "osm_type",
    "external_id",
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


def bool_to_csv(flag: bool) -> str:
    return "true" if flag else ""


def bool_to_excel(val: str) -> Optional[str]:
    return "Sim" if val == "true" else None


def cell_or_none(val: str) -> Optional[str]:
    return val if val != "" else None


def write_csv(path: Path, fieldnames: Sequence[str], rows: Iterable[Dict[str, object]]) -> int:
    count = 0
    with path.open("w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=fieldnames, extrasaction="ignore")
        writer.writeheader()
        for row in rows:
            writer.writerow(row)
            count += 1
    return count


def build_coverage_rows(records: List[Dict[str, str]]) -> Tuple[List[Dict[str, object]], List[Dict[str, object]]]:
    """
    Gera estatísticas oficiais para os 26 estados + DF e para as 5 regiões.
    Retorna (state_rows, region_rows).
    """
    by_uf: Dict[str, List[Dict[str, str]]] = defaultdict(list)
    for rec in records:
        uf = rec["uf"] or "NAO_IDENTIFICADO"
        by_uf[uf].append(rec)

    def summarize(group_type: str, code: str, name: str, region: str, items: List[Dict[str, str]]) -> Dict[str, object]:
        cities = {normalize_key(r["municipio"]) for r in items if r["municipio"]}
        type_counts = Counter(r["tipo"] for r in items)
        with_phone = sum(1 for r in items if r["telefone"] or r["whatsapp"])
        with_hours = sum(1 for r in items if r["horarios"])
        is_24h = sum(1 for r in items if r["funcionamento_24h"] == "true")
        incomplete = sum(1 for r in items if r["campos_incompletos"])
        possible_dups = sum(1 for r in items if r["possivel_duplicidade"])
        return {
            "nivel": group_type,
            "regiao": region,
            "uf": code,
            "nome_uf": name,
            "total_estabelecimentos": len(items),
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

    state_rows: List[Dict[str, object]] = []
    for uf in ALL_UFS_ORDERED:
        full_name, region = UF_INFO[uf]
        state_rows.append(summarize("UF", uf, full_name, region, by_uf.get(uf, [])))
    if by_uf.get("NAO_IDENTIFICADO"):
        state_rows.append(summarize("UF", "N/I", "UF não identificada", "Não identificada", by_uf["NAO_IDENTIFICADO"]))

    region_rows: List[Dict[str, object]] = []
    for region in ALL_REGIONS_ORDERED:
        items = [r for r in records if r["regiao"] == region]
        region_rows.append(summarize("REGIAO", region, region, region, items))
    region_rows.append(summarize("BRASIL", "BR", "Brasil (Total)", "Brasil", records))

    return state_rows, region_rows


def style_sheet_header(ws, header_row: int = 1) -> None:
    header_fill = PatternFill(start_color="1D7B62", end_color="1D7B62", fill_type="solid")
    header_font = Font(name="Calibri", size=11, bold=True, color="FFFFFF")
    for cell in ws[header_row]:
        cell.fill = header_fill
        cell.font = header_font
        cell.alignment = Alignment(horizontal="left", vertical="center", wrap_text=True)
    ws.row_dimensions[header_row].height = 24
    ws.freeze_panes = ws.cell(row=header_row + 1, column=1)
    if ws.max_row >= header_row and ws.max_column >= 1:
        ws.auto_filter.ref = f"A{header_row}:{get_column_letter(ws.max_column)}{ws.max_row}"


def autosize_columns(ws, max_width: int = 44) -> None:
    for col_idx in range(1, ws.max_column + 1):
        col_letter = get_column_letter(col_idx)
        max_len = 10
        # Amostra até 400 linhas para manter geração rápida
        step = max(1, ws.max_row // 400) if ws.max_row > 400 else 1
        for row_idx in range(1, ws.max_row + 1, step):
            val = ws.cell(row=row_idx, column=col_idx).value
            if val is not None:
                max_len = max(max_len, min(max_width, len(str(val)) + 3))
        ws.column_dimensions[col_letter].width = max_len


def write_excel_workbook(
    path: Path,
    records: List[Dict[str, str]],
    tag_counts: Dict[str, int],
    state_rows: List[Dict[str, object]],
    region_rows: List[Dict[str, object]],
) -> None:
    wb = openpyxl.Workbook()

    # 1. Aba Estabelecimentos
    ws_est = wb.active
    ws_est.title = "Estabelecimentos"
    ws_est.append([
        "ID Interno", "OSM ID", "OSM Type", "Nome", "Tipo", "Endereço", "Bairro",
        "Município", "UF", "Região", "CEP", "Latitude", "Longitude",
        "CRMV", "Fonte", "Status de verificação",
    ])
    for r in records:
        ws_est.append([
            r["id_interno"], int(r["osm_id"]), r["osm_type"],
            cell_or_none(r["nome"]), r["tipo_descricao"],
            cell_or_none(r["endereco"]), cell_or_none(r["bairro"]),
            cell_or_none(r["municipio"]), cell_or_none(r["uf"]), cell_or_none(r["regiao"]),
            cell_or_none(r["cep"]), float(r["latitude"]), float(r["longitude"]),
            cell_or_none(r["crmv"]), r["fonte"], r["status_verificacao"],
        ])
    style_sheet_header(ws_est)
    autosize_columns(ws_est)

    # 2. Aba Contatos
    ws_con = wb.create_sheet("Contatos")
    ws_con.append([
        "ID Interno", "OSM ID", "OSM Type", "Nome", "Município", "UF",
        "Telefone", "WhatsApp", "E-mail", "Website",
    ])
    for r in records:
        ws_con.append([
            r["id_interno"], int(r["osm_id"]), r["osm_type"],
            cell_or_none(r["nome"]), cell_or_none(r["municipio"]), cell_or_none(r["uf"]),
            cell_or_none(r["telefone"]), cell_or_none(r["whatsapp"]),
            cell_or_none(r["email"]), cell_or_none(r["website"]),
        ])
    style_sheet_header(ws_con)
    autosize_columns(ws_con)

    # 3. Aba Funcionamento
    ws_fun = wb.create_sheet("Funcionamento")
    ws_fun.append([
        "ID Interno", "OSM ID", "OSM Type", "Nome", "Município", "UF",
        "Horários", "Funcionamento 24 horas", "Atendimento de emergência",
    ])
    for r in records:
        ws_fun.append([
            r["id_interno"], int(r["osm_id"]), r["osm_type"],
            cell_or_none(r["nome"]), cell_or_none(r["municipio"]), cell_or_none(r["uf"]),
            cell_or_none(r["horarios"]),
            bool_to_excel(r["funcionamento_24h"]),
            bool_to_excel(r["atendimento_emergencia"]),
        ])
    style_sheet_header(ws_fun)
    autosize_columns(ws_fun)

    # 4. Aba Serviços
    ws_srv = wb.create_sheet("Serviços")
    ws_srv.append([
        "ID Interno", "OSM ID", "OSM Type", "Nome", "Tipo", "Município", "UF",
        "Atendimento de emergência", "Atendimento de animais silvestres",
        "Atendimento de animais exóticos", "Cirurgias", "Internação",
        "Especialidades", "Serviços", "CRMV",
    ])
    for r in records:
        ws_srv.append([
            r["id_interno"], int(r["osm_id"]), r["osm_type"],
            cell_or_none(r["nome"]), r["tipo_descricao"],
            cell_or_none(r["municipio"]), cell_or_none(r["uf"]),
            bool_to_excel(r["atendimento_emergencia"]),
            bool_to_excel(r["animais_silvestres"]),
            bool_to_excel(r["animais_exoticos"]),
            bool_to_excel(r["cirurgias"]),
            bool_to_excel(r["internacao"]),
            cell_or_none(r["especialidades"]),
            cell_or_none(r["servicos"]),
            cell_or_none(r["crmv"]),
        ])
    style_sheet_header(ws_srv)
    autosize_columns(ws_srv)

    # 5. Aba Cobertura
    ws_cob = wb.create_sheet("Cobertura")
    ws_cob.append([
        "Nível", "Região", "UF", "Nome", "Total de Estabelecimentos",
        "Municípios com Registros", "Clínicas", "Hospitais", "Consultórios",
        "Pet Shops c/ Vet", "Pronto-Socorros", "Outros",
        "Com Telefone", "Com Horários", "Identificados 24h",
        "Informações Incompletas", "Possíveis Duplicidades",
    ])
    for row in region_rows + state_rows:
        ws_cob.append([
            row["nivel"], row["regiao"], row["uf"], row["nome_uf"],
            row["total_estabelecimentos"], row["municipios_com_registros"],
            row["qtd_clinica"], row["qtd_hospital"], row["qtd_consultorio"],
            row["qtd_pet_shop_vet"], row["qtd_pronto_socorro"], row["qtd_outros"],
            row["com_telefone"], row["com_horarios"], row["identificados_24h"],
            row["informacoes_incompletas"], row["possiveis_duplicidades"],
        ])
    ws_cob.append([])
    ws_cob.append([
        "NOTA METODOLÓGICA:",
        "A ausência de registros em um município nesta planilha indica apenas ausência de mapeamento no OpenStreetMap até a data da extração, e NÃO significa ausência de clínicas veterinárias reais no município. Dados © contribuidores do OpenStreetMap (ODbL 1.0).",
    ])
    style_sheet_header(ws_cob)
    autosize_columns(ws_cob)

    # 6. Aba Auditoria
    ws_aud = wb.create_sheet("Auditoria")
    ws_aud.append([
        "ID Interno", "OSM ID", "OSM Type", "External ID", "Nome",
        "Município", "UF", "Origem UF", "Fonte",
        "Data de importação", "Data de atualização",
        "Status de verificação", "Possível duplicidade",
        "Campos incompletos", "Qtd Tags OSM",
    ])
    for r in records:
        ws_aud.append([
            r["id_interno"], int(r["osm_id"]), r["osm_type"], r["external_id"],
            cell_or_none(r["nome"]), cell_or_none(r["municipio"]),
            cell_or_none(r["uf"]), cell_or_none(r["uf_origem"]), r["fonte"],
            r["data_importacao"], r["data_atualizacao"],
            r["status_verificacao"], cell_or_none(r["possivel_duplicidade"]),
            cell_or_none(r["campos_incompletos"]), tag_counts.get(r["external_id"], 0),
        ])
    style_sheet_header(ws_aud)
    autosize_columns(ws_aud)

    wb.save(path)


# ---------------------------------------------------------------------------
# Pipeline principal
# ---------------------------------------------------------------------------

def run_extraction(pbf_path: Path, uf_geojson_path: Path, output_dir: Path) -> None:
    if not pbf_path.exists():
        raise FileNotFoundError(f"Arquivo PBF não encontrado: {pbf_path}")

    output_dir.mkdir(parents=True, exist_ok=True)
    started_at = dt.datetime.now(dt.timezone.utc)
    import_iso = started_at.strftime("%Y-%m-%dT%H:%M:%SZ")
    t0 = time.perf_counter()

    print(f"[BuscaVet] Iniciando extração nacional a partir de: {pbf_path} ({pbf_path.stat().st_size / (1024 * 1024):.1f} MB)")
    state_index = StatePolygonIndex.load(uf_geojson_path)
    print(f"[BuscaVet] Malha IBGE carregada: {len(state_index.states)} UFs")

    # Passagem 1 — filtra em C++ nodes, ways e relations com tags candidatas
    t1 = time.perf_counter()
    matched_objects, needed_node_ids, needed_way_ids, tagged_candidates = pass1_match_veterinary(pbf_path)
    pass1_sec = time.perf_counter() - t1
    print(
        f"[BuscaVet] Passagem 1 concluída em {pass1_sec:.1f}s | "
        f"Objetos com tags candidatas avaliados: {tagged_candidates:,} | "
        f"Estabelecimentos veterinários selecionados: {len(matched_objects):,}"
    )

    # Passagem 2 — se houver relations com ways, resolve seus node_refs em C++
    t2 = time.perf_counter()
    way_to_nodes, extra_node_ids = pass2_resolve_relation_ways(pbf_path, needed_way_ids)
    needed_node_ids.update(extra_node_ids)
    pass2_sec = time.perf_counter() - t2
    print(
        f"[BuscaVet] Passagem 2 concluída em {pass2_sec:.1f}s | "
        f"Ways de relations resolvidos: {len(way_to_nodes):,} | Total de nós para centróides: {len(needed_node_ids):,}"
    )

    # Passagem 3 — captura coordenadas somente dos nós necessários em C++
    t3 = time.perf_counter()
    node_coords = pass3_resolve_node_coords(pbf_path, needed_node_ids)
    pass3_sec = time.perf_counter() - t3
    print(f"[BuscaVet] Passagem 3 concluída em {pass3_sec:.1f}s | Coordenadas resolvidas: {len(node_coords):,}")

    # Normalização, validação geográfica e deduplicação por external_id
    seen_external_ids: Set[str] = set()
    exact_duplicates = 0
    invalid_coords = 0
    out_of_brazil = 0
    records: List[Dict[str, str]] = []
    raw_tag_rows: List[Dict[str, object]] = []
    tag_counts: Dict[str, int] = {}

    for raw in matched_objects:
        external_id = f"osm:{raw.osm_type}:{raw.osm_id}"
        if external_id in seen_external_ids:
            exact_duplicates += 1
            continue
        seen_external_ids.add(external_id)

        lat = raw.lat
        lon = raw.lon
        if raw.osm_type == "way":
            centroid = compute_centroid(raw.node_refs, node_coords)
            if centroid is not None:
                lat, lon = centroid
        elif raw.osm_type == "relation":
            all_refs = list(raw.member_nodes)
            for wid in raw.member_ways:
                all_refs.extend(way_to_nodes.get(wid, []))
            centroid = compute_centroid(all_refs, node_coords)
            if centroid is not None:
                lat, lon = centroid

        if lat is None or lon is None or not math.isfinite(lat) or not math.isfinite(lon):
            invalid_coords += 1
            continue

        if not (BRAZIL_MIN_LAT <= lat <= BRAZIL_MAX_LAT and BRAZIL_MIN_LON <= lon <= BRAZIL_MAX_LON):
            out_of_brazil += 1
            continue

        tags = raw.tags
        numeric_id = OSM_TYPE_OFFSETS[raw.osm_type] + raw.osm_id
        internal_id = f"BV-{OSM_TYPE_PREFIX[raw.osm_type]}-{raw.osm_id}"

        name = normalize_name(tags.get("name") or tags.get("official_name") or tags.get("short_name") or tags.get("brand"))
        address, neighborhood, city, cep = build_address(tags)

        uf = normalize_uf(tags.get("addr:state") or tags.get("is_in:state"))
        uf_origin = "OSM_TAG" if uf else ""
        if not uf:
            uf = state_index.lookup_uf(lat, lon)
            if uf:
                uf_origin = "IBGE_POLIGONO"
        region = UF_INFO[uf][1] if uf in UF_INFO else ""

        phone = normalize_phone(tags.get("phone") or tags.get("contact:phone") or tags.get("telephone"))
        whatsapp = normalize_whatsapp(tags.get("contact:whatsapp") or tags.get("whatsapp"))
        email = normalize_email(tags.get("email") or tags.get("contact:email"))
        website = normalize_website(tags.get("website") or tags.get("contact:website") or tags.get("url"))
        opening_hours = clean_whitespace(tags.get("opening_hours"))

        open_24h = detect_24h(tags, name)
        emergency = detect_emergency(tags, name, open_24h)
        wild = detect_wild(tags)
        exotic = detect_exotic(tags)
        surgery = detect_surgery(tags)
        hospitalization = detect_hospitalization(tags)

        est_type = classify_type(tags, name, open_24h, emergency)
        specialties = extract_specialties(tags, wild, exotic)
        services = extract_services(tags, open_24h, emergency, surgery, hospitalization)
        crmv = extract_crmv(tags)

        missing_fields: List[str] = []
        if not name:
            missing_fields.append("nome")
        if not address:
            missing_fields.append("endereco")
        if not city:
            missing_fields.append("municipio")
        if not phone and not whatsapp:
            missing_fields.append("telefone")
        if not opening_hours:
            missing_fields.append("horarios")

        if not missing_fields:
            verification_status = "OSM_COMPLETO"
        elif len(missing_fields) <= 2 and name:
            verification_status = "OSM_PARCIAL"
        else:
            verification_status = "OSM_INCOMPLETO"

        updated_iso = raw.timestamp or import_iso

        rec: Dict[str, str] = {
            "id": str(numeric_id),
            "id_interno": internal_id,
            "osm_id": str(raw.osm_id),
            "osm_type": raw.osm_type,
            "external_id": external_id,
            "nome": name,
            "tipo": est_type,
            "tipo_descricao": TYPE_LABELS[est_type],
            "endereco": address,
            "bairro": neighborhood,
            "municipio": city,
            "uf": uf,
            "regiao": region,
            "cep": cep,
            "latitude": f"{lat:.7f}",
            "longitude": f"{lon:.7f}",
            "telefone": phone,
            "email": email,
            "website": website,
            "whatsapp": whatsapp,
            "horarios": opening_hours,
            "funcionamento_24h": bool_to_csv(open_24h),
            "atendimento_emergencia": bool_to_csv(emergency),
            "animais_silvestres": bool_to_csv(wild),
            "animais_exoticos": bool_to_csv(exotic),
            "cirurgias": bool_to_csv(surgery),
            "internacao": bool_to_csv(hospitalization),
            "especialidades": "; ".join(specialties),
            "servicos": "; ".join(services),
            "crmv": crmv,
            "fonte": DATA_SOURCE_LABEL,
            "data_importacao": import_iso,
            "data_atualizacao": updated_iso,
            "status_verificacao": verification_status,
            "possivel_duplicidade": "",
            "uf_origem": uf_origin,
            "campos_incompletos": "; ".join(missing_fields),
        }
        records.append(rec)

        tag_counts[external_id] = len(tags)
        for k, v in sorted(tags.items()):
            raw_tag_rows.append({
                "id_interno": internal_id,
                "osm_type": raw.osm_type,
                "osm_id": raw.osm_id,
                "external_id": external_id,
                "tag_key": k,
                "tag_value": v,
            })

    # Ordenação determinística (UF, Município, Nome, ID)
    records.sort(key=lambda r: (r["uf"] or "ZZ", normalize_key(r["municipio"]), normalize_key(r["nome"]), int(r["id"])))

    # Sinalização de possíveis duplicidades geográficas (SEM apagar clínicas distintas)
    possible_geo_dups = flag_possible_geo_duplicates(records, radius_m=80.0)

    # Estatísticas de cobertura nacional
    state_rows, region_rows = build_coverage_rows(records)

    # Escrita dos 5 arquivos obrigatórios
    est_csv_path = output_dir / "buscavet_estabelecimentos.csv"
    est_xlsx_path = output_dir / "buscavet_estabelecimentos.xlsx"
    raw_tags_csv_path = output_dir / "buscavet_raw_tags.csv"
    coverage_csv_path = output_dir / "buscavet_cobertura_nacional.csv"
    log_csv_path = output_dir / "importacao_log.csv"

    write_csv(est_csv_path, ESTABLISHMENT_CSV_COLUMNS, records)
    write_csv(
        raw_tags_csv_path,
        ["id_interno", "osm_type", "osm_id", "external_id", "tag_key", "tag_value"],
        raw_tag_rows,
    )
    coverage_cols = [
        "nivel", "regiao", "uf", "nome_uf", "total_estabelecimentos",
        "municipios_com_registros", "qtd_clinica", "qtd_hospital", "qtd_consultorio",
        "qtd_pet_shop_vet", "qtd_pronto_socorro", "qtd_outros",
        "com_telefone", "com_horarios", "identificados_24h",
        "informacoes_incompletas", "possiveis_duplicidades",
    ]
    write_csv(coverage_csv_path, coverage_cols, region_rows + state_rows)
    write_excel_workbook(est_xlsx_path, records, tag_counts, state_rows, region_rows)

    total_sec = time.perf_counter() - t0
    incomplete_total = sum(1 for r in records if r["campos_incompletos"])
    with_phone_total = sum(1 for r in records if r["telefone"] or r["whatsapp"])
    with_hours_total = sum(1 for r in records if r["horarios"])
    total_24h = sum(1 for r in records if r["funcionamento_24h"] == "true")
    distinct_cities = len({(r["uf"], normalize_key(r["municipio"])) for r in records if r["municipio"]})
    osm_type_counts = Counter(r["osm_type"] for r in records)
    type_counts = Counter(r["tipo"] for r in records)

    log_row = {
        "data_importacao_utc": import_iso,
        "arquivo_origem": str(pbf_path.name),
        "tamanho_origem_mb": f"{pbf_path.stat().st_size / (1024 * 1024):.2f}",
        "objetos_candidatos_avaliados": tagged_candidates,
        "candidatos_veterinarios_encontrados": len(matched_objects),
        "estabelecimentos_extraidos": len(records),
        "qtd_nodes_extraidos": osm_type_counts.get("node", 0),
        "qtd_ways_extraidos": osm_type_counts.get("way", 0),
        "qtd_relations_extraidas": osm_type_counts.get("relation", 0),
        "duplicados_exatos_removidos": exact_duplicates,
        "possiveis_duplicidades_geo_sinalizadas": possible_geo_dups,
        "descartados_coordenada_invalida": invalid_coords,
        "descartados_fora_brasil": out_of_brazil,
        "com_telefone": with_phone_total,
        "com_horarios": with_hours_total,
        "identificados_24h": total_24h,
        "informacoes_incompletas": incomplete_total,
        "municipios_distintos_com_registros": distinct_cities,
        "tags_brutas_preservadas": len(raw_tag_rows),
        "tempo_total_segundos": f"{total_sec:.2f}",
        "licenca": "OpenStreetMap ODbL 1.0 (https://www.openstreetmap.org/copyright)",
    }

    # Mantém histórico de importações (append se já existir com mesmo cabeçalho)
    log_cols = list(log_row.keys())
    append_mode = log_csv_path.exists() and log_csv_path.stat().st_size > 0
    with log_csv_path.open("a" if append_mode else "w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=log_cols)
        if not append_mode:
            writer.writeheader()
        writer.writerow(log_row)

    # Relatório detalhado em stdout
    print("\n================ RESUMO DA EXTRAÇÃO NACIONAL BUSCAVET ================")
    print(f"Total efetivamente extraído: {len(records):,}")
    print(f"  - Nodes: {osm_type_counts.get('node', 0):,} | Ways: {osm_type_counts.get('way', 0):,} | Relations: {osm_type_counts.get('relation', 0):,}")
    print(f"  - Duplicados exatos por OSM ID removidos: {exact_duplicates:,}")
    print(f"  - Possíveis duplicidades geográficas sinalizadas (<=80m, mantidas): {possible_geo_dups:,}")
    print(f"  - Descartados (coord inválida / fora do Brasil): {invalid_coords:,} / {out_of_brazil:,}")
    print(f"  - Com telefone/WhatsApp: {with_phone_total:,} | Com horários: {with_hours_total:,} | 24h: {total_24h:,}")
    print(f"  - Registros com informações incompletas: {incomplete_total:,}")
    print(f"  - Municípios distintos com registros (addr:city): {distinct_cities:,}")
    print(f"  - Tags OSM originais preservadas: {len(raw_tag_rows):,}")
    print(f"  - Tempo total: {total_sec:.1f}s")
    print("\nPor tipo:")
    for t_key, t_label in TYPE_LABELS.items():
        print(f"  - {t_label}: {type_counts.get(t_key, 0):,}")
    print("\nPor região:")
    for rrow in region_rows:
        print(f"  - {rrow['nome_uf']}: {rrow['total_estabelecimentos']:,} ({rrow['municipios_com_registros']} municípios c/ addr:city)")
    print("\nPor estado (26 UFs + DF):")
    for srow in state_rows:
        print(f"  - {srow['uf']} ({srow['nome_uf']}): {srow['total_estabelecimentos']:,} | mun={srow['municipios_com_registros']} | tel={srow['com_telefone']} | hor={srow['com_horarios']} | 24h={srow['identificados_24h']} | incomp={srow['informacoes_incompletas']}")

    city_counter = Counter((r["municipio"], r["uf"]) for r in records if r["municipio"])
    print("\nTop 25 municípios por quantidade de registros:")
    for (city, uf), qty in city_counter.most_common(25):
        print(f"  - {city}/{uf}: {qty:,}")
    print("======================================================================\n")


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Extrator nacional de estabelecimentos veterinários do OpenStreetMap Brasil.")
    parser.add_argument(
        "--pbf",
        type=Path,
        default=repo_root / "data" / "raw" / "brazil-latest.osm.pbf",
        help="Caminho para o arquivo brazil-latest.osm.pbf",
    )
    parser.add_argument(
        "--uf-geojson",
        type=Path,
        default=repo_root / "data" / "raw" / "brazil-uf-boundaries.geojson",
        help="Caminho para a malha de UFs do IBGE (GeoJSON)",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=repo_root / "data" / "national",
        help="Diretório de saída dos arquivos CSV e Excel",
    )
    args = parser.parse_args()
    run_extraction(args.pbf, args.uf_geojson, args.output_dir)
    return 0


if __name__ == "__main__":
    sys.exit(main())
