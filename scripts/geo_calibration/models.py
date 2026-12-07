"""Modelos de domínio, enums e validações do módulo de calibração geográfica."""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum
from typing import Any, Dict, List, Optional, Tuple


# Limites geográficos válidos do território brasileiro (com margem segura)
BRAZIL_MIN_LAT = -34.0
BRAZIL_MAX_LAT = 5.5
BRAZIL_MIN_LON = -74.5
BRAZIL_MAX_LON = -34.0


class GeoStatus(str, Enum):
    """Classificação oficial do estado de calibração geográfica."""

    CONFIRMED_ENTRY = "CONFIRMED_ENTRY"
    ESTIMATED_ENTRY = "ESTIMATED_ENTRY"
    ADDRESS_LOCATION = "ADDRESS_LOCATION"
    ORIGINAL_LOCATION = "ORIGINAL_LOCATION"
    MANUAL_REVIEW = "MANUAL_REVIEW"


class EntryType(str, Enum):
    """Classificação do tipo de acesso/entrada física identificada."""

    MAIN_ENTRANCE = "MAIN_ENTRANCE"
    SECONDARY_ENTRANCE = "SECONDARY_ENTRANCE"
    VEHICLE_ACCESS = "VEHICLE_ACCESS"
    PEDESTRIAN_ACCESS = "PEDESTRIAN_ACCESS"
    UNIDENTIFIED_ENTRANCE = "UNIDENTIFIED_ENTRANCE"
    NONE = "NONE"


class GeoPrecisionLevel(str, Enum):
    """Nível de precisão geográfica da coordenada selecionada."""

    ENTRANCE_EXACT = "ENTRANCE_EXACT"
    BUILDING_ENTRANCE = "BUILDING_ENTRANCE"
    PROPERTY_ACCESS = "PROPERTY_ACCESS"
    ADDRESS_EXACT = "ADDRESS_EXACT"
    ADDRESS_APPROXIMATE = "ADDRESS_APPROXIMATE"
    STREET_LEVEL = "STREET_LEVEL"
    POSTCODE_LEVEL = "POSTCODE_LEVEL"
    NEIGHBORHOOD_LEVEL = "NEIGHBORHOOD_LEVEL"
    MUNICIPALITY_LEVEL = "MUNICIPALITY_LEVEL"
    OSM_POINT_UNVERIFIED = "OSM_POINT_UNVERIFIED"


def is_valid_brazil_coord(lat: Optional[float], lon: Optional[float]) -> bool:
    """Valida se latitude e longitude são números finitos dentro dos limites do Brasil."""
    if lat is None or lon is None:
        return False
    try:
        lat_f = float(lat)
        lon_f = float(lon)
    except (TypeError, ValueError):
        return False
    if lat_f != lat_f or lon_f != lon_f:  # NaN check
        return False
    return (BRAZIL_MIN_LAT <= lat_f <= BRAZIL_MAX_LAT) and (BRAZIL_MIN_LON <= lon_f <= BRAZIL_MAX_LON)


@dataclass(frozen=True)
class CalibrationConfig:
    """Parâmetros configuráveis e guardrails conservadores da calibração."""

    # Raio máximo de busca de edifícios/entradas ao redor da coordenada original
    search_radius_m: float = 90.0
    # Tolerância de vínculo topológico entre entrada e perímetro do edifício (quando não há vértice compartilhado)
    building_perimeter_tolerance_m: float = 2.5
    # Distância máxima para considerar um estabelecimento dentro ou colado à fachada de um edifício
    building_containment_buffer_m: float = 6.0
    # Distância máxima permitida para confirmar entrada automaticamente (sem vínculo direto por osm_id/relation)
    max_confirmed_displacement_m: float = 55.0
    # Distância máxima permitida para entrada estimada automaticamente
    max_estimated_displacement_m: float = 85.0
    # Distância máxima para considerar uma entrada conectada à rede viária por proximidade
    road_proximity_threshold_m: float = 25.0
    # Distância máxima para ligação via calçada/footway/service
    access_way_proximity_threshold_m: float = 12.0
    # Diferença máxima de score para considerar múltiplas entradas como ambíguas
    ambiguity_score_margin: float = 0.08
    # Separação mínima entre entradas candidatas para caracterizar ambiguidade real de fachada
    ambiguity_min_separation_m: float = 5.0
    # Limiares de deslocamento reportados nas estatísticas de auditoria (metros)
    report_displacement_thresholds_m: Tuple[float, ...] = (10.0, 25.0, 50.0, 100.0)
    # Limiar de confiança mínima para cada classe
    confirmed_min_confidence: float = 0.85
    estimated_min_confidence: float = 0.62


@dataclass
class EstablishmentRecord:
    """Representação de entrada de um estabelecimento veterinário da base nacional."""

    id: str
    id_interno: str
    osm_id: Optional[int]
    osm_type: str
    external_id: str
    cnpj: str
    nome: str
    tipo: str
    endereco: str
    bairro: str
    municipio: str
    uf: str
    regiao: str
    cep: str
    latitude_original: float
    longitude_original: float
    precisao_geografica: str
    fonte: str
    status_verificacao: str
    # Campos estruturados opcionais provenientes do RFB/CNEFE ou tags OSM
    logradouro: str = ""
    numero: str = ""
    cnefe_precisao: str = ""
    cnefe_tipo_resultado: str = ""
    cnefe_desvio_metros: Optional[float] = None
    osm_tags: Dict[str, str] = field(default_factory=dict)
    raw_row: Dict[str, str] = field(default_factory=dict)


@dataclass
class OsmEntrance:
    """Nó OSM candidato a entrada física ou ponto de acesso ao imóvel."""

    osm_id: int
    lat: float
    lon: float
    tags: Dict[str, str]
    entry_type: EntryType
    is_explicit_entrance: bool  # True para entrance=*, False para barrier=gate/acesso
    # IDs de buildings/ways/relations aos quais este nó está topologicamente ligado
    building_way_ids: List[int] = field(default_factory=list)
    road_way_ids: List[int] = field(default_factory=list)
    relation_ids: List[int] = field(default_factory=list)
    relation_roles: List[str] = field(default_factory=list)


@dataclass
class OsmBuilding:
    """Polígono de edifício ou objeto vetorial (way ou relation multipolygon/site) do OSM."""

    osm_id: int
    osm_type: str  # "way" | "relation"
    tags: Dict[str, str]
    # Coordenadas do anel externo [(lon, lat), ...] para compatibilidade com Shapely/GeoJSON
    ring_lonlat: List[Tuple[float, float]]
    node_ids: List[int] = field(default_factory=list)
    entrance_node_ids: List[int] = field(default_factory=list)
    relation_entrance_roles: Dict[int, str] = field(default_factory=dict)
    centroid_lat: float = 0.0
    centroid_lon: float = 0.0


@dataclass
class OsmRoadWay:
    """Trecho da rede viária do OSM (via pública ou caminho de acesso)."""

    osm_id: int
    highway: str
    name: str
    is_public_road: bool
    is_access_way: bool
    coords_lonlat: List[Tuple[float, float]]
    node_ids: List[int] = field(default_factory=list)


@dataclass
class CandidateEntrance:
    """Candidato avaliado durante a associação estabelecimento <-> entrada."""

    entrance_osm_id: Optional[int]
    lat: float
    lon: float
    entry_type: EntryType
    evidence_tier: int  # 1..5 conforme hierarquia oficial
    geo_source: str
    calibration_method: str
    score: float
    distance_from_original_m: float
    building_osm_id: Optional[int] = None
    building_osm_type: str = ""
    road_connected: bool = False
    road_connection_type: str = "UNVERIFIED"
    nearest_road_name: str = ""
    nearest_road_distance_m: Optional[float] = None
    cadastral_signals: List[str] = field(default_factory=list)
    rejection_reason: str = ""
    rejected: bool = False

    def to_audit_dict(self) -> Dict[str, Any]:
        return {
            "entrance_osm_id": self.entrance_osm_id,
            "lat": round(self.lat, 7),
            "lon": round(self.lon, 7),
            "entry_type": self.entry_type.value,
            "evidence_tier": self.evidence_tier,
            "geo_source": self.geo_source,
            "calibration_method": self.calibration_method,
            "score": round(self.score, 4),
            "distance_from_original_m": round(self.distance_from_original_m, 2),
            "building_osm_id": self.building_osm_id,
            "building_osm_type": self.building_osm_type,
            "road_connected": self.road_connected,
            "road_connection_type": self.road_connection_type,
            "nearest_road_name": self.nearest_road_name,
            "nearest_road_distance_m": (
                round(self.nearest_road_distance_m, 2)
                if self.nearest_road_distance_m is not None
                else None
            ),
            "cadastral_signals": self.cadastral_signals,
            "rejected": self.rejected,
            "rejection_reason": self.rejection_reason,
        }


@dataclass
class CalibrationDecision:
    """Resultado completo e auditável da calibração de um estabelecimento."""

    establishment_id: str
    id_interno: str
    nome: str
    uf: str
    municipio: str
    latitude_original: float
    longitude_original: float
    latitude_calibrated: Optional[float]
    longitude_calibrated: Optional[float]
    latitude_active: float
    longitude_active: float
    geo_status: GeoStatus
    geo_confidence: float
    geo_precision_level: GeoPrecisionLevel
    geo_source: str
    calibration_method: str
    entry_type: EntryType
    entry_verified: bool
    distance_from_original_meters: float
    calibrated_at: str
    decision_reason: str
    evidence_tier: int
    selected_entrance_osm_id: Optional[int] = None
    associated_building_osm_id: Optional[int] = None
    associated_building_osm_type: str = ""
    road_connected: bool = False
    road_connection_type: str = "UNVERIFIED"
    nearest_road_name: str = ""
    nearest_road_distance_m: Optional[float] = None
    candidate_count: int = 0
    rejected_candidate_count: int = 0
    candidates: List[CandidateEntrance] = field(default_factory=list)
    building_ring_lonlat: Optional[List[Tuple[float, float]]] = None
    connected_road_coords_lonlat: Optional[List[Tuple[float, float]]] = None
