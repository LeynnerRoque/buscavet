"""Normalização cadastral, comparação de endereços/nomes e cálculos geográficos."""

from __future__ import annotations

import math
import re
import unicodedata
from typing import Optional, Set, Tuple


STREET_PREFIX_MAP = {
    "r": "rua",
    "r.": "rua",
    "rua": "rua",
    "av": "avenida",
    "av.": "avenida",
    "avenida": "avenida",
    "al": "alameda",
    "al.": "alameda",
    "alameda": "alameda",
    "tv": "travessa",
    "tv.": "travessa",
    "trav": "travessa",
    "trav.": "travessa",
    "travessa": "travessa",
    "pc": "praca",
    "pca": "praca",
    "praca": "praca",
    "rod": "rodovia",
    "rod.": "rodovia",
    "rodovia": "rodovia",
    "est": "estrada",
    "estr": "estrada",
    "estrada": "estrada",
    "lg": "largo",
    "largo": "largo",
    "vd": "viaduto",
    "viaduto": "viaduto",
    "vl": "vila",
    "q": "quadra",
    "qd": "quadra",
    "quadra": "quadra",
    "st": "setor",
    "setor": "setor",
    "dr": "doutor",
    "dra": "doutora",
    "prof": "professor",
    "profa": "professora",
    "eng": "engenheiro",
    "cel": "coronel",
    "gen": "general",
    "maj": "major",
    "cap": "capitao",
    "pres": "presidente",
    "gov": "governador",
    "sen": "senador",
    "dep": "deputado",
    "ver": "vereador",
    "mal": "marechal",
    "brig": "brigadeiro",
    "alm": "almirante",
    "pe": "padre",
    "sto": "santo",
    "sta": "santa",
    "s": "sao",
    "ns": "nossa senhora",
}

STREET_STOPWORDS: Set[str] = {
    "rua", "avenida", "alameda", "travessa", "praca", "rodovia", "estrada",
    "largo", "via", "de", "da", "do", "das", "dos", "e",
}

BUSINESS_STOPWORDS: Set[str] = {
    "clinica", "veterinaria", "hospital", "veterinario", "consultorio",
    "pet", "shop", "petshop", "centro", "de", "da", "do", "das", "dos", "e",
    "ltda", "me", "epp", "eireli", "servicos", "veterinarios", "veterinarias",
    "atendimento", "medicina", "animal", "animais", "sa", "ss", "comercio",
    "agropecuaria", "banho", "tosa", "dr", "dra",
}

NO_NUMBER_VALUES: Set[str] = {"", "sn", "s n", "sem numero", "0", "00", "000", "km"}


def strip_accents(value: str) -> str:
    nfkd = unicodedata.normalize("NFKD", value)
    return "".join(ch for ch in nfkd if not unicodedata.combining(ch))


def normalize_text(value: Optional[str]) -> str:
    if not value:
        return ""
    cleaned = strip_accents(value).lower()
    return re.sub(r"[^a-z0-9]+", " ", cleaned).strip()


def normalize_cep(value: Optional[str]) -> str:
    if not value:
        return ""
    digits = re.sub(r"\D+", "", value)
    if len(digits) == 8 and digits != "00000000":
        return digits
    return ""


def normalize_housenumber(value: Optional[str]) -> str:
    """Normaliza número predial preservando apenas o número principal (ex: '1742-A' -> '1742')."""
    if not value:
        return ""
    norm = normalize_text(value)
    if norm in NO_NUMBER_VALUES:
        return ""
    m = re.search(r"\b(\d{1,6})\b", norm)
    if not m:
        return ""
    num = m.group(1).lstrip("0")
    return num if num else ""


def extract_street_and_number(address: str, explicit_street: str = "", explicit_number: str = "") -> Tuple[str, str]:
    """Extrai logradouro e número predial a partir dos campos estruturados ou do endereço formatado."""
    street = explicit_street.strip() if explicit_street else ""
    number = normalize_housenumber(explicit_number)

    if (not street or not number) and address:
        # Formato típico: "Avenida Brasil, 782 - Loja 07 - Centro"
        head = address.split(" - ")[0].strip()
        if "," in head:
            parts = head.split(",", 1)
            if not street:
                street = parts[0].strip()
            if not number:
                number = normalize_housenumber(parts[1])
        else:
            if not street:
                street = head
            if not number:
                m = re.search(r"\b(?:n|no|num|numero)?\s*(\d{1,6})\b$", normalize_text(head))
                if m:
                    number = normalize_housenumber(m.group(1))
    return street, number


def normalize_street(value: Optional[str]) -> str:
    if not value:
        return ""
    tokens = normalize_text(value).split()
    expanded: list[str] = []
    for tok in tokens:
        mapped = STREET_PREFIX_MAP.get(tok, tok)
        expanded.extend(mapped.split())
    return " ".join(expanded)


def street_tokens(value: Optional[str]) -> Set[str]:
    norm = normalize_street(value)
    if not norm:
        return set()
    return {t for t in norm.split() if t not in STREET_STOPWORDS and len(t) > 1}


def street_similarity(street_a: Optional[str], street_b: Optional[str]) -> float:
    """Calcula similaridade entre dois logradouros brasileiros (0.0 a 1.0)."""
    na = normalize_street(street_a)
    nb = normalize_street(street_b)
    if not na or not nb:
        return 0.0
    if na == nb:
        return 1.0
    ta = street_tokens(na)
    tb = street_tokens(nb)
    if not ta or not tb:
        return 1.0 if (na in nb or nb in na) else 0.0
    if ta == tb:
        return 0.98
    inter = len(ta & tb)
    if inter == 0:
        return 0.0
    jaccard = inter / len(ta | tb)
    containment = inter / min(len(ta), len(tb))
    return max(jaccard, 0.85 * containment if inter >= 2 else jaccard)


def name_similarity(name_a: Optional[str], name_b: Optional[str]) -> float:
    """Calcula similaridade semântica entre nomes de estabelecimentos (0.0 a 1.0)."""
    na = normalize_text(name_a)
    nb = normalize_text(name_b)
    if not na or not nb:
        return 0.0
    if na == nb:
        return 1.0
    if len(na) >= 6 and (na in nb or nb in na):
        return 0.90
    ta = {t for t in na.split() if t not in BUSINESS_STOPWORDS and len(t) > 1}
    tb = {t for t in nb.split() if t not in BUSINESS_STOPWORDS and len(t) > 1}
    if not ta or not tb:
        # Ambos só possuem palavras genéricas (ex: "Clínica Veterinária")
        return 0.35 if (na in nb or nb in na) else 0.0
    inter = len(ta & tb)
    if inter == 0:
        return 0.0
    return inter / max(len(ta), len(tb))


def cep_matches(cep_a: Optional[str], cep_b: Optional[str]) -> Optional[bool]:
    """Retorna True se compatíveis, False se conflitantes, None se algum estiver ausente."""
    ca = normalize_cep(cep_a)
    cb = normalize_cep(cep_b)
    if not ca or not cb:
        return None
    if ca == cb:
        return True
    # Mesmo prefixo de 5 dígitos indica mesma região/bairro; diferente indica conflito forte
    return False


def haversine_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    """Calcula distância geodésica em metros (fórmula de Haversine)."""
    r = 6_371_000.0
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2.0) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2.0) ** 2
    return 2.0 * r * math.asin(min(1.0, math.sqrt(a)))


def meters_to_deg_lat(meters: float) -> float:
    return meters / 111_320.0


def meters_to_deg_lon(meters: float, lat: float) -> float:
    cos_lat = max(0.1, math.cos(math.radians(lat)))
    return meters / (111_320.0 * cos_lat)


def approx_metric_coords(lon: float, lat: float, ref_lat: float, ref_lon: float) -> Tuple[float, float]:
    """Projeção local equiretangular (x, y) em metros ao redor de um ponto de referência."""
    x = (lon - ref_lon) * 111_320.0 * max(0.1, math.cos(math.radians(ref_lat)))
    y = (lat - ref_lat) * 111_320.0
    return x, y
