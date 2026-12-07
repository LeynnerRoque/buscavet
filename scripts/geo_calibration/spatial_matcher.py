"""Algoritmo espacial e cadastral de associação Estabelecimento <-> Edifício <-> Entrada <-> Rede Viária.

Implementa estritamente a hierarquia de evidências geográficas e a regra fundamental:
é preferível manter uma coordenada aproximada identificada como tal do que publicar
uma entrada física incorreta.
"""

from __future__ import annotations

import datetime as dt
from typing import Dict, List, Optional, Sequence, Set, Tuple

from shapely.geometry import LineString, Point, Polygon
from shapely.strtree import STRtree

from .models import (
    CalibrationConfig,
    CalibrationDecision,
    CandidateEntrance,
    EntryType,
    EstablishmentRecord,
    GeoPrecisionLevel,
    GeoStatus,
    OsmBuilding,
    OsmEntrance,
    OsmRoadWay,
    is_valid_brazil_coord,
)
from .normalization import (
    approx_metric_coords,
    cep_matches,
    extract_street_and_number,
    haversine_meters,
    meters_to_deg_lat,
    meters_to_deg_lon,
    name_similarity,
    normalize_cep,
    normalize_housenumber,
    normalize_text,
    street_similarity,
)
from .osm_evidence_extractor import OsmEvidenceStore, is_veterinary_osm_tags


COARSE_GEO_PRECISIONS: Set[str] = {
    "LOGRADOURO_CNEFE",
    "CEP_CNEFE",
    "BAIRRO_CNEFE",
    "MUNICIPIO_IBGE",
    "logradouro",
    "cep",
    "localidade",
    "municipio",
}

MULTI_TENANT_BUILDING_VALUES: Set[str] = {
    "mall",
    "commercial",
    "retail",
    "apartments",
    "office",
    "supermarket",
    "university",
    "hospital",
}

MULTI_TENANT_NAME_HINTS: Tuple[str, ...] = (
    "shopping",
    "galeria",
    "edificio",
    "condominio",
    "residencial",
    "center",
    "plaza",
    "mall",
    "empresarial",
)


def _metric_distance_to_geometry(lat: float, lon: float, geom) -> float:
    """Calcula distância em metros de (lat, lon) até uma geometria Shapely (lon, lat)."""
    if geom is None or geom.is_empty:
        return float("inf")
    pt = Point(lon, lat)
    if geom.geom_type in ("Polygon", "MultiPolygon") and geom.contains(pt):
        return 0.0

    # Projeção local em metros ao redor do ponto de consulta
    if geom.geom_type == "Point":
        return haversine_meters(lat, lon, geom.y, geom.x)
    if geom.geom_type == "LineString":
        pts_m = [approx_metric_coords(x, y, lat, lon) for x, y in geom.coords]
        return float(Point(0.0, 0.0).distance(LineString(pts_m)))
    if geom.geom_type == "Polygon":
        ext_m = [approx_metric_coords(x, y, lat, lon) for x, y in geom.exterior.coords]
        return float(Point(0.0, 0.0).distance(Polygon(ext_m)))
    return haversine_meters(lat, lon, geom.centroid.y, geom.centroid.x)


def _metric_distance_to_exterior(lat: float, lon: float, poly: Polygon) -> float:
    """Distância em metros até o contorno (perímetro) do polígono do edifício."""
    ext_m = [approx_metric_coords(x, y, lat, lon) for x, y in poly.exterior.coords]
    return float(Point(0.0, 0.0).distance(LineString(ext_m)))


class SpatialEvidenceIndex:
    """Índice espacial R-Tree (Shapely STRtree) sobre edifícios, entradas e vias do OSM."""

    def __init__(self, store: OsmEvidenceStore) -> None:
        self.store = store

        # 1) Edifícios (ways e relations)
        self.buildings: List[OsmBuilding] = []
        self.building_polys: List[Polygon] = []
        self.building_by_key: Dict[Tuple[str, int], int] = {}

        for b in store.buildings:
            if len(b.ring_lonlat) < 4:
                continue
            try:
                poly = Polygon(b.ring_lonlat)
                if not poly.is_valid:
                    poly = poly.buffer(0)
                if poly.is_empty or poly.geom_type != "Polygon":
                    continue
            except Exception:
                continue
            idx = len(self.buildings)
            self.buildings.append(b)
            self.building_polys.append(poly)
            self.building_by_key[(b.osm_type, b.osm_id)] = idx

        self.building_tree = STRtree(self.building_polys) if self.building_polys else None

        # 2) Entradas e acessos
        self.entrances: List[OsmEntrance] = list(store.entrances.values())
        self.entrance_pts: List[Point] = [Point(e.lon, e.lat) for e in self.entrances]
        self.entrance_by_id: Dict[int, OsmEntrance] = store.entrances
        self.entrance_tree = STRtree(self.entrance_pts) if self.entrance_pts else None

        # 3) Rede viária
        self.roads: List[OsmRoadWay] = []
        self.road_lines: List[LineString] = []
        self.public_road_nodes: Set[int] = set()
        self.access_ways_touching_public_road: Set[int] = set()

        for r in store.roads.values():
            if len(r.coords_lonlat) < 2:
                continue
            try:
                line = LineString(r.coords_lonlat)
                if line.is_empty:
                    continue
            except Exception:
                continue
            self.roads.append(r)
            self.road_lines.append(line)
            if r.is_public_road:
                self.public_road_nodes.update(r.node_ids)

        for r in self.roads:
            if r.is_access_way and any(nid in self.public_road_nodes for nid in r.node_ids):
                self.access_ways_touching_public_road.add(r.osm_id)

        self.road_tree = STRtree(self.road_lines) if self.road_lines else None

    def query_buildings(self, lat: float, lon: float, radius_m: float) -> List[Tuple[OsmBuilding, Polygon]]:
        if self.building_tree is None:
            return []
        dlat = meters_to_deg_lat(radius_m)
        dlon = meters_to_deg_lon(radius_m, lat)
        box = Polygon([
            (lon - dlon, lat - dlat),
            (lon + dlon, lat - dlat),
            (lon + dlon, lat + dlat),
            (lon - dlon, lat + dlat),
        ])
        idxs = self.building_tree.query(box)
        return [(self.buildings[int(i)], self.building_polys[int(i)]) for i in idxs]

    def query_entrances(self, lat: float, lon: float, radius_m: float) -> List[OsmEntrance]:
        if self.entrance_tree is None:
            return []
        dlat = meters_to_deg_lat(radius_m)
        dlon = meters_to_deg_lon(radius_m, lat)
        box = Polygon([
            (lon - dlon, lat - dlat),
            (lon + dlon, lat - dlat),
            (lon + dlon, lat + dlat),
            (lon - dlon, lat + dlat),
        ])
        idxs = self.entrance_tree.query(box)
        return [self.entrances[int(i)] for i in idxs]

    def query_roads(self, lat: float, lon: float, radius_m: float) -> List[Tuple[OsmRoadWay, LineString]]:
        if self.road_tree is None:
            return []
        dlat = meters_to_deg_lat(radius_m)
        dlon = meters_to_deg_lon(radius_m, lat)
        box = Polygon([
            (lon - dlon, lat - dlat),
            (lon + dlon, lat - dlat),
            (lon + dlon, lat + dlat),
            (lon - dlon, lat + dlat),
        ])
        idxs = self.road_tree.query(box)
        return [(self.roads[int(i)], self.road_lines[int(i)]) for i in idxs]

    def check_road_connectivity(
        self,
        entrance: OsmEntrance,
        config: CalibrationConfig,
    ) -> Tuple[bool, str, str, Optional[float], Optional[List[Tuple[float, float]]]]:
        """Verifica conectividade real de uma entrada com a rede viária sem deslocar o ponto para a via."""
        # 1) Conexão topológica direta (vértice compartilhado com via pública)
        for rid in entrance.road_way_ids:
            road = self.store.roads.get(rid)
            if road and road.is_public_road:
                return True, "TOPOLOGICAL_DIRECT", road.name, 0.0, road.coords_lonlat

        # 2) Conexão topológica via caminho de acesso (footway/service/steps) ligado à via pública
        for rid in entrance.road_way_ids:
            road = self.store.roads.get(rid)
            if road and road.is_access_way:
                if rid in self.access_ways_touching_public_road:
                    return True, "TOPOLOGICAL_ACCESS_WAY", road.name, 0.0, road.coords_lonlat

        # 3) Proximidade espacial a via pública ou caminho de acesso conectado
        nearby_roads = self.query_roads(entrance.lat, entrance.lon, max(config.road_proximity_threshold_m, 35.0))
        best_public: Optional[Tuple[float, OsmRoadWay]] = None
        best_access: Optional[Tuple[float, OsmRoadWay]] = None

        for road, line in nearby_roads:
            dist_m = _metric_distance_to_geometry(entrance.lat, entrance.lon, line)
            if road.is_public_road:
                if best_public is None or dist_m < best_public[0]:
                    best_public = (dist_m, road)
            elif road.is_access_way and road.osm_id in self.access_ways_touching_public_road:
                if best_access is None or dist_m < best_access[0]:
                    best_access = (dist_m, road)

        if best_access is not None and best_access[0] <= config.access_way_proximity_threshold_m:
            road_name = best_public[1].name if (best_public and best_public[1].name) else best_access[1].name
            return True, "NEAR_ACCESS_WAY", road_name, best_access[0], best_access[1].coords_lonlat

        if best_public is not None and best_public[0] <= config.road_proximity_threshold_m:
            return True, "NEAR_PUBLIC_ROAD", best_public[1].name, best_public[0], best_public[1].coords_lonlat

        nearest_d = best_public[0] if best_public is not None else None
        nearest_n = best_public[1].name if best_public is not None else ""
        return False, "UNVERIFIED", nearest_n, nearest_d, None


def _is_multi_tenant_building(tags: Dict[str, str]) -> bool:
    bval = (tags.get("building") or "").strip().lower()
    sval = (tags.get("shop") or "").strip().lower()
    if sval == "mall" or bval in MULTI_TENANT_BUILDING_VALUES:
        return True
    name_norm = normalize_text(tags.get("name") or "")
    return any(hint in name_norm for hint in MULTI_TENANT_NAME_HINTS)


def _has_other_business_conflict(est_name: str, tags: Dict[str, str]) -> bool:
    """Detecta se um elemento OSM pertence explicitamente a outro comércio vizinho não veterinário."""
    if is_veterinary_osm_tags(tags):
        return False

    obj_name = (tags.get("name") or "").strip()
    if obj_name and name_similarity(est_name, obj_name) >= 0.55:
        return False

    amenity = (tags.get("amenity") or "").strip().lower()
    shop = (tags.get("shop") or "").strip().lower()
    office = (tags.get("office") or "").strip().lower()
    healthcare = (tags.get("healthcare") or "").strip().lower()

    if shop in {"mall", "department_store"}:
        return False
    if shop and shop not in {"pet", "pet_grooming", "agrarian", "farm"}:
        return True
    if amenity and amenity not in {"veterinary", "animal_boarding", "animal_shelter", "parking"}:
        return True
    if healthcare and healthcare not in {"veterinary", "clinic"}:
        return True
    if office and obj_name and name_similarity(est_name, obj_name) < 0.4:
        return True
    return False


def evaluate_cadastral_consistency(
    est: EstablishmentRecord,
    est_street: str,
    est_number: str,
    est_cep: str,
    tags: Dict[str, str],
    is_same_osm_object: bool = False,
) -> Tuple[bool, str, List[str], float]:
    """Avalia consistência cadastral entre estabelecimento e elemento OSM.

    Retorna: (aceito, motivo_rejeicao, sinais_positivos, bonus_score).
    """
    signals: List[str] = []
    bonus = 0.0

    # 1) Conflito explícito de município
    obj_city = normalize_text(tags.get("addr:city") or "")
    est_city = normalize_text(est.municipio)
    if obj_city and est_city and obj_city != est_city and obj_city not in est_city and est_city not in obj_city:
        return False, "CITY_CONFLICT", [], 0.0

    # 2) Conflito explícito de número predial (proteção contra imóvel vizinho)
    obj_num = normalize_housenumber(tags.get("addr:housenumber") or "")
    if obj_num and est_number:
        if obj_num != est_number:
            return False, f"NEIGHBOR_HOUSENUMBER_CONFLICT(est={est_number},osm={obj_num})", [], 0.0
        signals.append("HOUSENUMBER_EXACT_MATCH")
        bonus += 0.16

    # 3) Consistência de logradouro
    obj_street = (tags.get("addr:street") or "").strip()
    if obj_street and est_street:
        ssim = street_similarity(est_street, obj_street)
        if ssim < 0.55:
            return False, f"STREET_CONFLICT(sim={ssim:.2f})", [], 0.0
        if ssim >= 0.75:
            signals.append("STREET_MATCH")
            bonus += 0.12
        else:
            signals.append("STREET_PARTIAL_MATCH")
            bonus += 0.05

    # 4) Consistência de CEP
    obj_cep = normalize_cep(tags.get("addr:postcode") or "")
    if obj_cep and est_cep:
        cm = cep_matches(est_cep, obj_cep)
        if cm is True:
            signals.append("CEP_EXACT_MATCH")
            bonus += 0.06
        elif obj_cep[:5] != est_cep[:5]:
            return False, f"CEP_PREFIX_CONFLICT(est={est_cep},osm={obj_cep})", [], 0.0

    # 5) Conflito com outro estabelecimento vizinho ou correspondência de nome
    if not is_same_osm_object:
        if _has_other_business_conflict(est.nome, tags):
            return False, "NEIGHBOR_BUSINESS_CONFLICT", [], 0.0

        obj_name = (tags.get("name") or "").strip()
        if obj_name and est.nome:
            nsim = name_similarity(est.nome, obj_name)
            if nsim >= 0.65:
                signals.append("NAME_MATCH")
                bonus += 0.18
            elif is_veterinary_osm_tags(tags) and nsim == 0.0 and not ("HOUSENUMBER_EXACT_MATCH" in signals and "STREET_MATCH" in signals):
                # Outro estabelecimento veterinário com nome totalmente distinto
                return False, "OTHER_VET_NAME_CONFLICT", [], 0.0

    if is_same_osm_object:
        signals.append("DIRECT_OSM_ID_MATCH")
        bonus += 0.22

    return True, "", signals, bonus


def _map_original_precision(est: EstablishmentRecord) -> GeoPrecisionLevel:
    raw = (est.precisao_geografica or est.cnefe_precisao or "").strip().upper()
    mapping = {
        "ENDERECO_EXATO": GeoPrecisionLevel.ADDRESS_EXACT,
        "NUMERO": GeoPrecisionLevel.ADDRESS_EXACT,
        "NUMERO_APROXIMADO": GeoPrecisionLevel.ADDRESS_APPROXIMATE,
        "LOGRADOURO_CNEFE": GeoPrecisionLevel.STREET_LEVEL,
        "LOGRADOURO": GeoPrecisionLevel.STREET_LEVEL,
        "CEP_CNEFE": GeoPrecisionLevel.POSTCODE_LEVEL,
        "CEP": GeoPrecisionLevel.POSTCODE_LEVEL,
        "BAIRRO_CNEFE": GeoPrecisionLevel.NEIGHBORHOOD_LEVEL,
        "LOCALIDADE": GeoPrecisionLevel.NEIGHBORHOOD_LEVEL,
        "MUNICIPIO_IBGE": GeoPrecisionLevel.MUNICIPALITY_LEVEL,
        "MUNICIPIO": GeoPrecisionLevel.MUNICIPALITY_LEVEL,
        "OSM_EXATO": GeoPrecisionLevel.OSM_POINT_UNVERIFIED,
        "OSM_CENTROIDE": GeoPrecisionLevel.OSM_POINT_UNVERIFIED,
    }
    return mapping.get(raw, GeoPrecisionLevel.OSM_POINT_UNVERIFIED)


def _fallback_decision(
    est: EstablishmentRecord,
    est_street: str,
    est_number: str,
    calibrated_at: str,
    rejected_candidates: List[CandidateEntrance],
) -> CalibrationDecision:
    """Fallback conservador (Tiers 4 e 5): nunca afirma entrada física sem evidência."""
    orig_prec = _map_original_precision(est)

    # Tier 4: Coordenada individual de endereço do CNEFE 2022 ou nó OSM com endereço completo
    is_cnefe_exact = (
        (est.precisao_geografica or "").upper() == "ENDERECO_EXATO"
        or (est.cnefe_precisao or "").lower() == "numero"
    )
    is_osm_exact_address = (
        est.osm_type == "node"
        and bool(est.osm_tags.get("addr:street"))
        and bool(normalize_housenumber(est.osm_tags.get("addr:housenumber")))
    )

    if is_cnefe_exact:
        return CalibrationDecision(
            establishment_id=est.id,
            id_interno=est.id_interno,
            nome=est.nome,
            uf=est.uf,
            municipio=est.municipio,
            latitude_original=est.latitude_original,
            longitude_original=est.longitude_original,
            latitude_calibrated=None,
            longitude_calibrated=None,
            latitude_active=est.latitude_original,
            longitude_active=est.longitude_original,
            geo_status=GeoStatus.ADDRESS_LOCATION,
            geo_confidence=0.52,
            geo_precision_level=GeoPrecisionLevel.ADDRESS_EXACT,
            geo_source="IBGE_CNEFE_2022",
            calibration_method="CNEFE_EXACT_ADDRESS_RETAINED",
            entry_type=EntryType.NONE,
            entry_verified=False,
            distance_from_original_meters=0.0,
            calibrated_at=calibrated_at,
            decision_reason="Nenhuma entrada física mapeada associável; mantida coordenada individual de endereço exato do CNEFE 2022.",
            evidence_tier=4,
            candidate_count=0,
            rejected_candidate_count=len(rejected_candidates),
            candidates=rejected_candidates,
        )

    if is_osm_exact_address:
        return CalibrationDecision(
            establishment_id=est.id,
            id_interno=est.id_interno,
            nome=est.nome,
            uf=est.uf,
            municipio=est.municipio,
            latitude_original=est.latitude_original,
            longitude_original=est.longitude_original,
            latitude_calibrated=None,
            longitude_calibrated=None,
            latitude_active=est.latitude_original,
            longitude_active=est.longitude_original,
            geo_status=GeoStatus.ADDRESS_LOCATION,
            geo_confidence=0.55,
            geo_precision_level=GeoPrecisionLevel.ADDRESS_EXACT,
            geo_source="OSM_ADDRESS_NODE",
            calibration_method="OSM_EXACT_ADDRESS_RETAINED",
            entry_type=EntryType.NONE,
            entry_verified=False,
            distance_from_original_meters=0.0,
            calibrated_at=calibrated_at,
            decision_reason="Nenhuma entrada física identificada; mantida coordenada OSM com endereço completo (logradouro + número).",
            evidence_tier=4,
            candidate_count=0,
            rejected_candidate_count=len(rejected_candidates),
            candidates=rejected_candidates,
        )

    # Tier 5: Coordenada original mantida sem evidência superior
    src = "OSM_ORIGINAL" if est.osm_id is not None else "RFB_CNEFE_ORIGINAL"
    base_conf = 0.42 if orig_prec == GeoPrecisionLevel.OSM_POINT_UNVERIFIED else (
        0.35 if orig_prec == GeoPrecisionLevel.ADDRESS_APPROXIMATE else 0.20
    )
    reason = (
        f"Mantida coordenada original ({est.precisao_geografica or 'sem precisão informada'}): "
        "sem entrada física associável com consistência espacial e cadastral."
    )
    if rejected_candidates:
        reason += f" ({len(rejected_candidates)} candidato(s) próximo(s) rejeitado(s) por critério conservador)."

    return CalibrationDecision(
        establishment_id=est.id,
        id_interno=est.id_interno,
        nome=est.nome,
        uf=est.uf,
        municipio=est.municipio,
        latitude_original=est.latitude_original,
        longitude_original=est.longitude_original,
        latitude_calibrated=None,
        longitude_calibrated=None,
        latitude_active=est.latitude_original,
        longitude_active=est.longitude_original,
        geo_status=GeoStatus.ORIGINAL_LOCATION,
        geo_confidence=base_conf,
        geo_precision_level=orig_prec,
        geo_source=src,
        calibration_method="ORIGINAL_COORDINATE_RETAINED",
        entry_type=EntryType.NONE,
        entry_verified=False,
        distance_from_original_meters=0.0,
        calibrated_at=calibrated_at,
        decision_reason=reason,
        evidence_tier=5,
        candidate_count=0,
        rejected_candidate_count=len(rejected_candidates),
        candidates=rejected_candidates,
    )


def calibrate_establishment(
    est: EstablishmentRecord,
    index: SpatialEvidenceIndex,
    config: CalibrationConfig,
    calibrated_at: Optional[str] = None,
) -> CalibrationDecision:
    """Executa a calibração conservadora por entrada física para um único estabelecimento."""
    ts = calibrated_at or dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    if not is_valid_brazil_coord(est.latitude_original, est.longitude_original):
        return CalibrationDecision(
            establishment_id=est.id,
            id_interno=est.id_interno,
            nome=est.nome,
            uf=est.uf,
            municipio=est.municipio,
            latitude_original=est.latitude_original,
            longitude_original=est.longitude_original,
            latitude_calibrated=None,
            longitude_calibrated=None,
            latitude_active=est.latitude_original,
            longitude_active=est.longitude_original,
            geo_status=GeoStatus.MANUAL_REVIEW,
            geo_confidence=0.0,
            geo_precision_level=GeoPrecisionLevel.MUNICIPALITY_LEVEL,
            geo_source="INVALID_COORDINATE",
            calibration_method="INVALID_ORIGINAL_COORDINATE",
            entry_type=EntryType.NONE,
            entry_verified=False,
            distance_from_original_meters=0.0,
            calibrated_at=ts,
            decision_reason="Coordenada original inválida ou fora dos limites territoriais do Brasil.",
            evidence_tier=5,
        )

    est_street, est_number = extract_street_and_number(
        est.endereco,
        explicit_street=est.logradouro or est.osm_tags.get("addr:street", ""),
        explicit_number=est.numero or est.osm_tags.get("addr:housenumber", ""),
    )
    est_cep = normalize_cep(est.cep or est.osm_tags.get("addr:postcode", ""))
    is_coarse_origin = (est.precisao_geografica or "") in COARSE_GEO_PRECISIONS or (est.cnefe_precisao or "") in COARSE_GEO_PRECISIONS

    valid_candidates: List[CandidateEntrance] = []
    rejected_candidates: List[CandidateEntrance] = []
    seen_entrance_ids: Set[int] = set()
    building_geoms: Dict[Tuple[str, int], List[Tuple[float, float]]] = {}
    candidate_road_geoms: Dict[int, Optional[List[Tuple[float, float]]]] = {}
    multi_tenant_flags: Dict[int, bool] = {}

    def register_candidate(
        ent: OsmEntrance,
        tier: int,
        geo_source: str,
        method: str,
        base_score: float,
        signals: List[str],
        building: Optional[OsmBuilding] = None,
        is_multi_tenant: bool = False,
    ) -> None:
        if ent.osm_id in seen_entrance_ids:
            return
        seen_entrance_ids.add(ent.osm_id)
        if not is_valid_brazil_coord(ent.lat, ent.lon):
            return

        dist_m = haversine_meters(est.latitude_original, est.longitude_original, ent.lat, ent.lon)
        road_conn, road_type, road_name, road_dist, road_coords = index.check_road_connectivity(ent, config)
        candidate_road_geoms[ent.osm_id] = road_coords
        multi_tenant_flags[ent.osm_id] = is_multi_tenant

        score = base_score
        sig_list = list(signals)

        # Bonificação por tipo de entrada
        if ent.entry_type == EntryType.MAIN_ENTRANCE:
            score += 0.08
            sig_list.append("ENTRY_MAIN")
        elif ent.entry_type == EntryType.SECONDARY_ENTRANCE:
            score -= 0.08
            sig_list.append("ENTRY_SECONDARY")
        elif ent.entry_type == EntryType.VEHICLE_ACCESS:
            score -= 0.02
            sig_list.append("ENTRY_VEHICLE")
        elif ent.entry_type == EntryType.PEDESTRIAN_ACCESS:
            score += 0.03
            sig_list.append("ENTRY_PEDESTRIAN")

        # Conectividade com a rede viária e correspondência da rua frontal
        if road_conn:
            sig_list.append(f"ROAD_{road_type}")
            score += 0.05 if road_type.startswith("TOPOLOGICAL") else 0.03
            if road_name and est_street:
                rsim = street_similarity(est_street, road_name)
                if rsim >= 0.75:
                    score += 0.08
                    sig_list.append("FRONT_ROAD_STREET_MATCH")
                elif rsim < 0.35 and road_dist is not None and road_dist <= 15.0:
                    # Entrada voltada para outra rua (possível entrada lateral/fundos)
                    score -= 0.04
                    sig_list.append("FRONT_ROAD_DIFFERENT_STREET")

        # Penalização suave por distância grande (sem distorcer evidência direta)
        if dist_m > 30.0:
            score -= min(0.12, (dist_m - 30.0) / 500.0)

        score = max(0.0, min(0.99, score))

        if building is not None:
            building_geoms[(building.osm_type, building.osm_id)] = building.ring_lonlat

        valid_candidates.append(
            CandidateEntrance(
                entrance_osm_id=ent.osm_id,
                lat=ent.lat,
                lon=ent.lon,
                entry_type=ent.entry_type,
                evidence_tier=tier,
                geo_source=geo_source,
                calibration_method=method,
                score=score,
                distance_from_original_m=dist_m,
                building_osm_id=building.osm_id if building else None,
                building_osm_type=building.osm_type if building else "",
                road_connected=road_conn,
                road_connection_type=road_type,
                nearest_road_name=road_name,
                nearest_road_distance_m=road_dist,
                cadastral_signals=sig_list,
            )
        )

    # =========================================================================
    # TIER 1: Entrada explicitamente mapeada no OSM e associada ao estabelecimento
    # =========================================================================

    # 1A) O próprio nó OSM do estabelecimento já possui tag entrance=*
    if est.osm_type == "node" and est.osm_id is not None and est.osm_id in index.entrance_by_id:
        own_ent = index.entrance_by_id[est.osm_id]
        if own_ent.is_explicit_entrance:
            register_candidate(
                own_ent,
                tier=1,
                geo_source="OSM_ENTRANCE_NODE",
                method="OSM_DIRECT_ENTRANCE_TAG",
                base_score=0.95,
                signals=["DIRECT_OSM_ID_MATCH", "EXPLICIT_ENTRANCE_TAG"],
            )

    # 1B) Entradas próximas com tags explícitas veterinárias ou vínculo cadastral direto
    nearby_entrances = index.query_entrances(est.latitude_original, est.longitude_original, config.search_radius_m)
    for ent in nearby_entrances:
        if ent.osm_id in seen_entrance_ids:
            continue
        dist_m = haversine_meters(est.latitude_original, est.longitude_original, ent.lat, ent.lon)
        if dist_m > config.search_radius_m:
            continue

        same_obj = (est.osm_type == "node" and est.osm_id == ent.osm_id)
        ok, rej_reason, signals, bonus = evaluate_cadastral_consistency(
            est, est_street, est_number, est_cep, ent.tags, is_same_osm_object=same_obj
        )
        if not ok:
            rejected_candidates.append(
                CandidateEntrance(
                    entrance_osm_id=ent.osm_id,
                    lat=ent.lat,
                    lon=ent.lon,
                    entry_type=ent.entry_type,
                    evidence_tier=1,
                    geo_source="OSM_ENTRANCE_NODE",
                    calibration_method="REJECTED_CADASTRAL_CONFLICT",
                    score=0.0,
                    distance_from_original_m=dist_m,
                    rejected=True,
                    rejection_reason=rej_reason,
                )
            )
            continue

        if ent.is_explicit_entrance:
            has_direct_vet = is_veterinary_osm_tags(ent.tags)
            has_exact_addr = "HOUSENUMBER_EXACT_MATCH" in signals and "STREET_MATCH" in signals
            has_name = "NAME_MATCH" in signals

            if has_direct_vet and (same_obj or has_name or has_exact_addr or dist_m <= 25.0):
                register_candidate(
                    ent,
                    tier=1,
                    geo_source="OSM_ENTRANCE_NODE",
                    method="OSM_VETERINARY_ENTRANCE_NODE",
                    base_score=0.84 + min(0.14, bonus),
                    signals=signals + ["VETERINARY_TAGGED_ENTRANCE"],
                )
            elif has_exact_addr and (not is_coarse_origin or dist_m <= 60.0):
                register_candidate(
                    ent,
                    tier=1,
                    geo_source="OSM_ENTRANCE_NODE",
                    method="OSM_ADDRESS_MATCHED_ENTRANCE_NODE",
                    base_score=0.78 + min(0.14, bonus),
                    signals=signals + ["EXACT_ADDRESS_ON_ENTRANCE"],
                )

    # =========================================================================
    # TIER 2 & TIER 3: Associação com edifício correspondente + entradas / acessos
    # =========================================================================
    est_pt = Point(est.longitude_original, est.latitude_original)
    nearby_buildings = index.query_buildings(est.latitude_original, est.longitude_original, config.search_radius_m)

    # Garante inclusão do próprio way/relation do estabelecimento se existir no índice
    if est.osm_type in {"way", "relation"} and est.osm_id is not None:
        own_idx = index.building_by_key.get((est.osm_type, est.osm_id))
        if own_idx is not None:
            own_pair = (index.buildings[own_idx], index.building_polys[own_idx])
            if not any(b.osm_type == own_pair[0].osm_type and b.osm_id == own_pair[0].osm_id for b, _ in nearby_buildings):
                nearby_buildings.append(own_pair)

    matched_buildings: List[Tuple[OsmBuilding, Polygon, str, List[str], float, bool]] = []

    for b, poly in nearby_buildings:
        is_own_building = (est.osm_type == b.osm_type and est.osm_id == b.osm_id)
        ok, rej_reason, b_signals, b_bonus = evaluate_cadastral_consistency(
            est, est_street, est_number, est_cep, b.tags, is_same_osm_object=is_own_building
        )
        if not ok:
            # Registra rejeição caso este edifício contenha entradas (auditoria de rejeição de vizinhos)
            for eid in b.entrance_node_ids:
                ent = index.entrance_by_id.get(eid)
                if ent:
                    rejected_candidates.append(
                        CandidateEntrance(
                            entrance_osm_id=ent.osm_id,
                            lat=ent.lat,
                            lon=ent.lon,
                            entry_type=ent.entry_type,
                            evidence_tier=2,
                            geo_source="OSM_BUILDING_ENTRANCE",
                            calibration_method="REJECTED_NEIGHBOR_BUILDING",
                            score=0.0,
                            distance_from_original_m=haversine_meters(est.latitude_original, est.longitude_original, ent.lat, ent.lon),
                            building_osm_id=b.osm_id,
                            building_osm_type=b.osm_type,
                            rejected=True,
                            rejection_reason=f"BUILDING_{rej_reason}",
                        )
                    )
            continue

        contains_pt = poly.contains(est_pt)
        dist_to_b = 0.0 if contains_pt else _metric_distance_to_geometry(est.latitude_original, est.longitude_original, poly)
        has_exact_addr = "HOUSENUMBER_EXACT_MATCH" in b_signals and "STREET_MATCH" in b_signals
        has_name = "NAME_MATCH" in b_signals
        is_vet_b = is_veterinary_osm_tags(b.tags)
        is_multi = _is_multi_tenant_building(b.tags)

        # Regra anti-vizinho: não associar edifício apenas por proximidade!
        match_mode = ""
        if is_own_building:
            match_mode = "OWN_OSM_BUILDING"
        elif has_exact_addr and dist_to_b <= config.search_radius_m:
            match_mode = "BUILDING_EXACT_ADDRESS_MATCH"
        elif has_name and (is_vet_b or contains_pt or dist_to_b <= 35.0):
            match_mode = "BUILDING_NAME_MATCH"
        elif contains_pt and not is_coarse_origin:
            # Contenção espacial real (ex: nó OSM ou endereço CNEFE exato/aproximado dentro do polígono)
            if (est.precisao_geografica or "").upper() in {"OSM_EXATO", "OSM_CENTROIDE", "ENDERECO_EXATO"} or (est.cnefe_precisao or "").lower() == "numero":
                match_mode = "BUILDING_SPATIAL_CONTAINMENT"
        elif (
            dist_to_b <= config.building_containment_buffer_m
            and not is_coarse_origin
            and ((est.precisao_geografica or "").upper() in {"OSM_EXATO", "ENDERECO_EXATO"} or (est.cnefe_precisao or "").lower() == "numero")
            and not b.tags.get("addr:housenumber")
        ):
            # Ponto CNEFE exato / OSM exato encostado na fachada (<= 6 m) sem conflito cadastral
            match_mode = "BUILDING_FACADE_PROXIMITY_EXACT_ORIGIN"

        if match_mode:
            matched_buildings.append((b, poly, match_mode, b_signals, b_bonus, is_multi))

    # Prioriza edifícios com vínculo mais forte (próprio OSM > endereço exato > nome > contenção)
    mode_priority = {
        "OWN_OSM_BUILDING": 0,
        "BUILDING_EXACT_ADDRESS_MATCH": 1,
        "BUILDING_NAME_MATCH": 2,
        "BUILDING_SPATIAL_CONTAINMENT": 3,
        "BUILDING_FACADE_PROXIMITY_EXACT_ORIGIN": 4,
    }
    matched_buildings.sort(key=lambda item: mode_priority.get(item[2], 9))

    # Se existe um edifício com contenção/vínculo direto, não misturar com edifícios secundários só por buffer
    if matched_buildings and mode_priority[matched_buildings[0][2]] <= 3:
        best_prio = mode_priority[matched_buildings[0][2]]
        matched_buildings = [m for m in matched_buildings if mode_priority[m[2]] <= max(best_prio, 2)]

    for b, poly, match_mode, b_signals, b_bonus, is_multi in matched_buildings:
        # Coleta entradas topologicamente no edifício + entradas no perímetro (<= 2.5 m)
        b_ent_candidates: List[Tuple[OsmEntrance, str]] = []
        seen_local: Set[int] = set()

        for eid in b.entrance_node_ids:
            ent = index.entrance_by_id.get(eid)
            if ent and eid not in seen_local:
                seen_local.add(eid)
                role = b.relation_entrance_roles.get(eid, "vertex")
                b_ent_candidates.append((ent, f"RELATION_{role.upper()}" if b.osm_type == "relation" else "VERTEX"))

        for ent in nearby_entrances:
            if ent.osm_id in seen_local:
                continue
            perim_d = _metric_distance_to_exterior(ent.lat, ent.lon, poly)
            if ent.is_explicit_entrance and perim_d <= config.building_perimeter_tolerance_m:
                seen_local.add(ent.osm_id)
                b_ent_candidates.append((ent, "PERIMETER"))
            elif not ent.is_explicit_entrance and perim_d <= 20.0:
                # Ponto de acesso (barrier=gate etc.) associado ao imóvel
                seen_local.add(ent.osm_id)
                b_ent_candidates.append((ent, "PROPERTY_GATE"))

        for ent, attach_kind in b_ent_candidates:
            ok_e, rej_e, e_signals, e_bonus = evaluate_cadastral_consistency(
                est, est_street, est_number, est_cep, ent.tags, is_same_osm_object=False
            )
            if not ok_e:
                rejected_candidates.append(
                    CandidateEntrance(
                        entrance_osm_id=ent.osm_id,
                        lat=ent.lat,
                        lon=ent.lon,
                        entry_type=ent.entry_type,
                        evidence_tier=2 if ent.is_explicit_entrance else 3,
                        geo_source="OSM_BUILDING_ENTRANCE" if ent.is_explicit_entrance else "OSM_PROPERTY_ACCESS",
                        calibration_method="REJECTED_ENTRANCE_CADASTRAL_CONFLICT",
                        score=0.0,
                        distance_from_original_m=haversine_meters(est.latitude_original, est.longitude_original, ent.lat, ent.lon),
                        building_osm_id=b.osm_id,
                        building_osm_type=b.osm_type,
                        rejected=True,
                        rejection_reason=rej_e,
                    )
                )
                continue

            combined_signals = list(dict.fromkeys(b_signals + e_signals + [match_mode, f"ATTACH_{attach_kind}"]))
            if is_multi:
                combined_signals.append("MULTI_TENANT_BUILDING")

            # Tier 1 se for relation explícita do próprio estabelecimento com role entrance/main_entrance
            if match_mode == "OWN_OSM_BUILDING" and attach_kind.startswith("RELATION_"):
                register_candidate(
                    ent,
                    tier=1,
                    geo_source="OSM_RELATION_ENTRANCE",
                    method="OSM_RELATION_ROLE_ENTRANCE",
                    base_score=0.91 + min(0.06, e_bonus),
                    signals=combined_signals,
                    building=b,
                    is_multi_tenant=is_multi and not ("NAME_MATCH" in e_signals or "HOUSENUMBER_EXACT_MATCH" in e_signals),
                )
            elif ent.is_explicit_entrance and attach_kind in {"VERTEX", "PERIMETER", "RELATION_VERTEX"}:
                # Tier 2: Entrada mapeada no edifício correspondente
                base_map = {
                    "OWN_OSM_BUILDING": 0.87,
                    "BUILDING_EXACT_ADDRESS_MATCH": 0.83,
                    "BUILDING_NAME_MATCH": 0.82,
                    "BUILDING_SPATIAL_CONTAINMENT": 0.74,
                    "BUILDING_FACADE_PROXIMITY_EXACT_ORIGIN": 0.66,
                }
                base = base_map.get(match_mode, 0.65)
                if attach_kind == "VERTEX":
                    base += 0.03
                base += min(0.10, b_bonus * 0.4 + e_bonus * 0.6)
                method = "OSM_BUILDING_VERTEX_ENTRANCE" if attach_kind == "VERTEX" else "OSM_BUILDING_PERIMETER_ENTRANCE"
                register_candidate(
                    ent,
                    tier=2,
                    geo_source="OSM_BUILDING_ENTRANCE",
                    method=method,
                    base_score=base,
                    signals=combined_signals,
                    building=b,
                    is_multi_tenant=is_multi and not ("NAME_MATCH" in e_signals or "HOUSENUMBER_EXACT_MATCH" in e_signals),
                )
            elif attach_kind == "PROPERTY_GATE":
                # Tier 3: Ponto de acesso (portão/gate) associado ao imóvel e conectado à via pública
                road_conn, _, _, _, _ = index.check_road_connectivity(ent, config)
                if not road_conn:
                    rejected_candidates.append(
                        CandidateEntrance(
                            entrance_osm_id=ent.osm_id,
                            lat=ent.lat,
                            lon=ent.lon,
                            entry_type=ent.entry_type,
                            evidence_tier=3,
                            geo_source="OSM_PROPERTY_ACCESS",
                            calibration_method="REJECTED_DISCONNECTED_ACCESS",
                            score=0.0,
                            distance_from_original_m=haversine_meters(est.latitude_original, est.longitude_original, ent.lat, ent.lon),
                            building_osm_id=b.osm_id,
                            building_osm_type=b.osm_type,
                            rejected=True,
                            rejection_reason="ACCESS_NOT_CONNECTED_TO_ROAD",
                        )
                    )
                    continue
                if match_mode in {"OWN_OSM_BUILDING", "BUILDING_EXACT_ADDRESS_MATCH", "BUILDING_NAME_MATCH", "BUILDING_SPATIAL_CONTAINMENT"}:
                    register_candidate(
                        ent,
                        tier=3,
                        geo_source="OSM_PROPERTY_ACCESS",
                        method="OSM_ACCESS_GATE_ROAD_LINK",
                        base_score=0.66 + min(0.08, b_bonus * 0.3 + e_bonus * 0.4),
                        signals=combined_signals,
                        building=b,
                        is_multi_tenant=is_multi,
                    )

    # =========================================================================
    # Sem candidato de entrada (Tiers 1–3) -> Fallback para Tiers 4 e 5
    # =========================================================================
    if not valid_candidates:
        return _fallback_decision(est, est_street, est_number, ts, rejected_candidates)

    # Ordenação por hierarquia de evidências -> score -> menor deslocamento
    valid_candidates.sort(key=lambda c: (c.evidence_tier, -c.score, c.distance_from_original_m))
    top = valid_candidates[0]
    all_audit_candidates = valid_candidates + rejected_candidates

    # Detecção de ambiguidade entre múltiplas entradas físicas distintas
    is_ambiguous = False
    ambiguity_detail = ""
    if len(valid_candidates) >= 2:
        second = valid_candidates[1]
        sep_m = haversine_meters(top.lat, top.lon, second.lat, second.lon)
        same_tier = top.evidence_tier == second.evidence_tier
        close_score = (top.score - second.score) <= config.ambiguity_score_margin
        top_is_main_only = (
            top.entry_type == EntryType.MAIN_ENTRANCE
            and second.entry_type != EntryType.MAIN_ENTRANCE
        )
        top_has_exclusive_front_street = (
            "FRONT_ROAD_STREET_MATCH" in top.cadastral_signals
            and "FRONT_ROAD_STREET_MATCH" not in second.cadastral_signals
        )
        if same_tier and close_score and sep_m >= config.ambiguity_min_separation_m and not top_is_main_only and not top_has_exclusive_front_street:
            is_ambiguous = True
            ambiguity_detail = (
                f"Múltiplas entradas candidatas com evidência equivalente "
                f"(osm:{top.entrance_osm_id} score={top.score:.2f} vs osm:{second.entrance_osm_id} score={second.score:.2f}, separação={sep_m:.1f}m)."
            )

    # Verificação de limites de deslocamento e edifício multi-inquilino
    is_direct_link = "DIRECT_OSM_ID_MATCH" in top.cadastral_signals or "OWN_OSM_BUILDING" in top.cadastral_signals
    is_multi_unverified = multi_tenant_flags.get(top.entrance_osm_id or -1, False)

    b_ring = (
        building_geoms.get((top.building_osm_type, top.building_osm_id))
        if top.building_osm_id is not None
        else None
    )
    road_geom = candidate_road_geoms.get(top.entrance_osm_id or -1)

    # Decisão final de status e confiança
    if is_ambiguous:
        status = GeoStatus.MANUAL_REVIEW
        precision = GeoPrecisionLevel.BUILDING_ENTRANCE if top.evidence_tier <= 2 else GeoPrecisionLevel.PROPERTY_ACCESS
        verified = False
        method = "AMBIGUOUS_MULTIPLE_ENTRANCES"
        reason = ambiguity_detail
    elif top.distance_from_original_m > config.max_estimated_displacement_m and not is_direct_link:
        status = GeoStatus.MANUAL_REVIEW
        precision = GeoPrecisionLevel.BUILDING_ENTRANCE if top.evidence_tier <= 2 else GeoPrecisionLevel.PROPERTY_ACCESS
        verified = False
        method = "DISPLACEMENT_EXCEEDS_THRESHOLD"
        reason = (
            f"Deslocamento candidato ({top.distance_from_original_m:.1f}m) excede o limite seguro "
            f"({config.max_estimated_displacement_m:.0f}m) sem vínculo direto por OSM ID; enviado para revisão manual."
        )
    elif is_multi_unverified and top.evidence_tier >= 2:
        status = GeoStatus.MANUAL_REVIEW
        precision = GeoPrecisionLevel.BUILDING_ENTRANCE
        verified = False
        method = "MULTI_TENANT_BUILDING_AMBIGUITY"
        reason = (
            "Edifício comercial/multi-inquilino associado sem confirmação exclusiva da entrada da clínica; "
            "enviado para revisão manual."
        )
    elif (
        top.evidence_tier in (1, 2)
        and top.score >= config.confirmed_min_confidence
        and (top.distance_from_original_m <= config.max_confirmed_displacement_m or is_direct_link)
        and top.entry_type != EntryType.SECONDARY_ENTRANCE
    ):
        status = GeoStatus.CONFIRMED_ENTRY
        precision = GeoPrecisionLevel.ENTRANCE_EXACT if top.evidence_tier == 1 else GeoPrecisionLevel.BUILDING_ENTRANCE
        verified = True
        method = top.calibration_method
        reason = (
            f"Entrada física associada com alta confiança (tier {top.evidence_tier}, score={top.score:.2f}, "
            f"sinais={','.join(top.cadastral_signals)})."
        )
    elif top.score >= config.estimated_min_confidence:
        status = GeoStatus.ESTIMATED_ENTRY
        precision = GeoPrecisionLevel.BUILDING_ENTRANCE if top.evidence_tier <= 2 else GeoPrecisionLevel.PROPERTY_ACCESS
        verified = False
        method = top.calibration_method
        reason = (
            f"Entrada candidata estimada com evidências consistentes (tier {top.evidence_tier}, score={top.score:.2f}, "
            f"sinais={','.join(top.cadastral_signals)})."
        )
    else:
        status = GeoStatus.MANUAL_REVIEW
        precision = GeoPrecisionLevel.BUILDING_ENTRANCE if top.evidence_tier <= 2 else GeoPrecisionLevel.PROPERTY_ACCESS
        verified = False
        method = "LOW_CONFIDENCE_CANDIDATE"
        reason = (
            f"Candidato de entrada com confiança insuficiente ({top.score:.2f} < {config.estimated_min_confidence:.2f}); "
            "encaminhado para revisão manual."
        )

    # Em simulação, latitude_active/longitude_active permanecem sempre iguais às coordenadas originais!
    return CalibrationDecision(
        establishment_id=est.id,
        id_interno=est.id_interno,
        nome=est.nome,
        uf=est.uf,
        municipio=est.municipio,
        latitude_original=est.latitude_original,
        longitude_original=est.longitude_original,
        latitude_calibrated=round(top.lat, 7),
        longitude_calibrated=round(top.lon, 7),
        latitude_active=est.latitude_original,
        longitude_active=est.longitude_original,
        geo_status=status,
        geo_confidence=round(top.score, 4),
        geo_precision_level=precision,
        geo_source=top.geo_source,
        calibration_method=method,
        entry_type=top.entry_type,
        entry_verified=verified,
        distance_from_original_meters=round(top.distance_from_original_m, 2),
        calibrated_at=ts,
        decision_reason=reason,
        evidence_tier=top.evidence_tier,
        selected_entrance_osm_id=top.entrance_osm_id,
        associated_building_osm_id=top.building_osm_id,
        associated_building_osm_type=top.building_osm_type,
        road_connected=top.road_connected,
        road_connection_type=top.road_connection_type,
        nearest_road_name=top.nearest_road_name,
        nearest_road_distance_m=round(top.nearest_road_distance_m, 2) if top.nearest_road_distance_m is not None else None,
        candidate_count=len(valid_candidates),
        rejected_candidate_count=len(rejected_candidates),
        candidates=all_audit_candidates,
        building_ring_lonlat=b_ring,
        connected_road_coords_lonlat=road_geom,
    )
