"""Extrator de evidências geográficas do OpenStreetMap Brasil (PyOsmium + DuckDB cache).

Extrai de `brazil-latest.osm.pbf` apenas os elementos relevantes dentro da Região de
Interesse (ROI) ao redor dos estabelecimentos da base nacional:
  - Nós de entrada explícita (`entrance=*`) e pontos de acesso (`barrier=gate|lift_gate|swing_gate|entrance`);
  - Nós veterinários / endereço explícito (`amenity=veterinary`, `healthcare=veterinary|clinic`, `veterinary=yes`);
  - Polígonos de edifícios (`building=*`) e áreas veterinárias (ways e relations multipolygon/site/building);
  - Rede viária (`highway=*`), separando vias públicas de caminhos de acesso (`footway`, `service`, `steps`, `path`).

Preserva a topologia real entre vértices (nó de entrada pertencente ao contorno do
edifício e/ou conectado diretamente a um trecho da rede viária) e armazena cache em DuckDB.
"""

from __future__ import annotations

import gc
import json
import math
import os
import tempfile
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Set, Tuple

import duckdb
import osmium

from .models import (
    EntryType,
    EstablishmentRecord,
    OsmBuilding,
    OsmEntrance,
    OsmRoadWay,
    is_valid_brazil_coord,
)


# Célula espacial de 0.002° (~220 m); expansão ±1 célula garante >=220 m ao redor de cada ponto
ROI_CELL_SCALE = 500.0  # 1 / 0.002

PUBLIC_ROAD_HIGHWAYS: Set[str] = {
    "motorway",
    "trunk",
    "primary",
    "secondary",
    "tertiary",
    "unclassified",
    "residential",
    "living_street",
    "pedestrian",
    "road",
    "motorway_link",
    "trunk_link",
    "primary_link",
    "secondary_link",
    "tertiary_link",
}

ACCESS_WAY_HIGHWAYS: Set[str] = {
    "service",
    "footway",
    "path",
    "steps",
    "track",
    "corridor",
    "cycleway",
}

ACCESS_BARRIER_VALUES: Set[str] = {
    "gate",
    "lift_gate",
    "swing_gate",
    "entrance",
    "sally_port",
    "kissing_gate",
}

VET_RELEVANT_KEYS: Tuple[str, ...] = (
    "entrance",
    "barrier",
    "building",
    "highway",
    "amenity",
    "healthcare",
    "veterinary",
    "addr:housenumber",
    "type",
)

TAGS_TO_KEEP: Set[str] = {
    "entrance",
    "barrier",
    "access",
    "foot",
    "motor_vehicle",
    "vehicle",
    "building",
    "building:levels",
    "building:part",
    "highway",
    "service",
    "name",
    "alt_name",
    "brand",
    "operator",
    "amenity",
    "healthcare",
    "veterinary",
    "shop",
    "office",
    "addr:street",
    "addr:housenumber",
    "addr:postcode",
    "addr:city",
    "addr:suburb",
    "addr:state",
    "addr:unit",
    "addr:full",
    "type",
    "wheelchair",
    "door",
    "level",
}


def classify_osm_entry_type(
    tags: Dict[str, str],
    relation_roles: Sequence[str] = (),
    connected_road_highways: Sequence[str] = (),
) -> EntryType:
    """Classifica o tipo físico de entrada a partir das tags OSM, papéis de relação e via conectada."""
    entrance_val = (tags.get("entrance") or "").strip().lower()
    barrier_val = (tags.get("barrier") or "").strip().lower()
    roles_lower = {r.strip().lower() for r in relation_roles if r}
    highways_lower = {h.strip().lower() for h in connected_road_highways if h}
    motor = (tags.get("motor_vehicle") or tags.get("vehicle") or "").strip().lower()
    foot = (tags.get("foot") or "").strip().lower()

    if entrance_val == "main" or "main_entrance" in roles_lower:
        return EntryType.MAIN_ENTRANCE

    if entrance_val in {"garage", "parking"} or motor in {"yes", "designated", "permissive", "customers"}:
        if barrier_val in {"lift_gate", "swing_gate", "gate"} or entrance_val in {"garage", "parking"} or "service" in highways_lower:
            return EntryType.VEHICLE_ACCESS

    if barrier_val in {"lift_gate", "swing_gate"}:
        return EntryType.VEHICLE_ACCESS

    if entrance_val in {"pedestrian"} or (foot in {"yes", "designated"} and motor in {"no", "private", ""}):
        if entrance_val == "pedestrian" or highways_lower & {"footway", "steps", "pedestrian", "path"}:
            return EntryType.PEDESTRIAN_ACCESS

    if entrance_val in {"secondary", "service", "emergency", "exit", "staircase", "delivery", "back"}:
        return EntryType.SECONDARY_ENTRANCE

    if barrier_val in ACCESS_BARRIER_VALUES:
        if highways_lower & {"service", "track"}:
            return EntryType.VEHICLE_ACCESS
        if highways_lower & {"footway", "steps", "pedestrian", "path"}:
            return EntryType.PEDESTRIAN_ACCESS
        return EntryType.UNIDENTIFIED_ENTRANCE

    if entrance_val in {"yes", "shop", "home", "office", "public", "customer"} or "entrance" in roles_lower:
        if entrance_val in {"shop", "public", "customer"}:
            return EntryType.MAIN_ENTRANCE
        return EntryType.UNIDENTIFIED_ENTRANCE

    if entrance_val:
        return EntryType.UNIDENTIFIED_ENTRANCE

    return EntryType.NONE


def is_veterinary_osm_tags(tags: Dict[str, str]) -> bool:
    """Verifica se as tags OSM identificam diretamente um estabelecimento veterinário."""
    amenity = (tags.get("amenity") or "").strip().lower()
    healthcare = (tags.get("healthcare") or "").strip().lower()
    vet = (tags.get("veterinary") or "").strip().lower()
    if amenity == "veterinary":
        return True
    if healthcare == "veterinary":
        return True
    if vet in {"yes", "clinic", "hospital", "true", "1"}:
        return True
    if healthcare == "clinic":
        name_blob = (tags.get("name") or "").lower()
        if "vet" in name_blob or "animal" in name_blob or "pet" in name_blob:
            return True
    return False


def is_entrance_or_access_node(tags: Dict[str, str]) -> Tuple[bool, bool]:
    """Retorna (eh_candidato_acesso, eh_entrance_explicito)."""
    ent = (tags.get("entrance") or "").strip().lower()
    if ent and ent not in {"no", "false", "0"}:
        return True, True
    bar = (tags.get("barrier") or "").strip().lower()
    if bar in ACCESS_BARRIER_VALUES:
        return True, False
    return False, False


def roi_cell(lat: float, lon: float) -> Tuple[int, int]:
    return (int(math.floor(lat * ROI_CELL_SCALE)), int(math.floor(lon * ROI_CELL_SCALE)))


def build_roi_cells(establishments: Iterable[EstablishmentRecord], expand_cells: int = 1) -> Set[Tuple[int, int]]:
    """Constrói conjunto de células espaciais ao redor de todos os estabelecimentos."""
    cells: Set[Tuple[int, int]] = set()
    for est in establishments:
        if not is_valid_brazil_coord(est.latitude_original, est.longitude_original):
            continue
        clat, clon = roi_cell(est.latitude_original, est.longitude_original)
        for dlat in range(-expand_cells, expand_cells + 1):
            for dlon in range(-expand_cells, expand_cells + 1):
                cells.add((clat + dlat, clon + dlon))
    return cells


@dataclass
class OsmEvidenceStore:
    """Coleção em memória de todas as evidências OSM extraídas na ROI nacional."""

    entrances: Dict[int, OsmEntrance] = field(default_factory=dict)
    buildings: List[OsmBuilding] = field(default_factory=list)
    roads: Dict[int, OsmRoadWay] = field(default_factory=dict)
    # Nós veterinários/endereço explícitos no OSM (mesmo sem tag entrance) para referência cruzada
    vet_osm_nodes: Dict[int, Tuple[float, float, Dict[str, str]]] = field(default_factory=dict)
    # Relações que ligam explicitamente um objeto veterinário/edifício a nós de entrada
    relation_links: Dict[int, Dict[str, object]] = field(default_factory=dict)
    stats: Dict[str, object] = field(default_factory=dict)

    def finalize_topology(self) -> None:
        """Reclassifica tipos de entrada considerando vias conectadas e papéis de relações."""
        for ent in self.entrances.values():
            road_highways = [
                self.roads[rid].highway for rid in ent.road_way_ids if rid in self.roads
            ]
            ent.entry_type = classify_osm_entry_type(
                ent.tags,
                relation_roles=ent.relation_roles,
                connected_road_highways=road_highways,
            )


def _filter_tags(osm_tags) -> Dict[str, str]:
    return {t.k: t.v for t in osm_tags if t.k in TAGS_TO_KEEP}


def _polygon_centroid(ring_lonlat: Sequence[Tuple[float, float]]) -> Tuple[float, float]:
    pts = list(ring_lonlat)
    if len(pts) > 1 and pts[0] == pts[-1]:
        pts = pts[:-1]
    if not pts:
        return 0.0, 0.0
    avg_lon = sum(p[0] for p in pts) / len(pts)
    avg_lat = sum(p[1] for p in pts) / len(pts)
    return avg_lat, avg_lon


def extract_osm_evidence_from_pbf(
    pbf_path: Path,
    establishments: Sequence[EstablishmentRecord],
    location_storage: str = "id_tracker",
    cache_dir: Optional[Path] = None,
) -> OsmEvidenceStore:
    """Extrai evidências OSM da ROI nacional via PyOsmium C++ IdTracker (baixo consumo de RAM e alta velocidade).

    Pipeline em C++ nativo (evita iterar milhões de ways fora da ROI em Python):
      1. Passagem 1 (NODE + KeyFilter): captura todos os nós de entrada (`entrance=*`),
         acesso (`barrier=gate|lift_gate|...`) e veterinários dentro da ROI dos estabelecimentos.
      2. Resolução reversa em C++ (`IdTracker.complete_backward_references`): descobre todos os
         edifícios (`building=*`), vias (`highway=*`) e relações (`multipolygon`/`building`/`site`)
         que contêm ou referenciam esses nós de entrada/acesso.
      3. Resolução direta em C++ (`IdTracker.complete_forward_references`): inclui todos os vértices
         e membros das geometrias selecionadas.
      4. Passagem de materialização (`IdTracker.id_filter()`): lê somente as entidades relevantes,
         constrói polígonos de edifícios, trechos da rede viária e vínculos topológicos.
      5. Expansão de 1 salto na rede viária: para caminhos de acesso (`footway`/`service`/`steps`)
         conectados a entradas, resolve em C++ a via pública (`highway=*`) onde desembocam.
    """
    t0 = time.perf_counter()
    roi_cells = build_roi_cells(establishments, expand_cells=1)

    target_osm_nodes: Set[int] = {
        est.osm_id for est in establishments if est.osm_type == "node" and est.osm_id is not None
    }
    target_osm_ways: Set[int] = {
        est.osm_id for est in establishments if est.osm_type == "way" and est.osm_id is not None
    }
    target_osm_rels: Set[int] = {
        est.osm_id for est in establishments if est.osm_type == "relation" and est.osm_id is not None
    }

    store = OsmEvidenceStore()
    tracker = osmium.IdTracker()

    for wid in target_osm_ways:
        tracker.add_way(wid)
    for rid in target_osm_rels:
        tracker.add_relation(rid)

    # -------------------------------------------------------------------------
    # Passagem 1 (C++ EntityFilter(NODE) + KeyFilter): entradas, acessos e nós vet na ROI
    # -------------------------------------------------------------------------
    scanned_nodes = 0
    fp_nodes = (
        osmium.FileProcessor(str(pbf_path))
        .with_filter(osmium.filter.EntityFilter(osmium.osm.NODE))
        .with_filter(osmium.filter.EmptyTagFilter())
        .with_filter(osmium.filter.KeyFilter("entrance", "barrier", "amenity", "healthcare", "veterinary"))
    )
    for obj in fp_nodes:
        scanned_nodes += 1
        if not obj.location.valid():
            continue
        lat = float(obj.location.lat)
        lon = float(obj.location.lon)
        nid = int(obj.id)
        if nid not in target_osm_nodes and roi_cell(lat, lon) not in roi_cells:
            continue

        tags = _filter_tags(obj.tags)
        is_acc, is_exp = is_entrance_or_access_node(tags)
        if is_acc:
            store.entrances[nid] = OsmEntrance(
                osm_id=nid,
                lat=lat,
                lon=lon,
                tags=tags,
                entry_type=classify_osm_entry_type(tags),
                is_explicit_entrance=is_exp,
            )
            tracker.add_node(nid)
        if nid in target_osm_nodes or is_veterinary_osm_tags(tags):
            store.vet_osm_nodes[nid] = (lat, lon, tags)
            tracker.add_node(nid)

    # -------------------------------------------------------------------------
    # Passagem 2 (C++ IdTracker): descobre apenas ways (relation_depth=0 para evitar rotas/limites gigantes)
    # -------------------------------------------------------------------------
    tracker.complete_forward_references(str(pbf_path), relation_depth=0)

    # -------------------------------------------------------------------------
    # Passagem 3 (C++ EntityFilter(WAY|RELATION)): filtra somente edifícios, vias e relações relevantes
    # -------------------------------------------------------------------------
    raw_ways: Dict[int, Tuple[Dict[str, str], List[int]]] = {}
    raw_relations: List[Tuple[int, Dict[str, str], List[Tuple[str, int, str]]]] = []
    needed_node_ids: Set[int] = set()
    missing_rel_way_ids: Set[int] = set()

    scanned_ways = 0
    scanned_relations = 0

    fp_ways = (
        osmium.FileProcessor(str(pbf_path))
        .with_filter(osmium.filter.EntityFilter(osmium.osm.WAY))
        .with_filter(tracker.id_filter())
        .with_filter(osmium.filter.EmptyTagFilter())
        .with_filter(osmium.filter.KeyFilter("building", "highway", "amenity", "healthcare", "veterinary"))
    )
    for w in fp_ways:
        scanned_ways += 1
        wid = int(w.id)
        tags = _filter_tags(w.tags)
        hw = (tags.get("highway") or "").strip().lower()
        bval = (tags.get("building") or "").strip().lower()
        keep_road = hw in PUBLIC_ROAD_HIGHWAYS or hw in ACCESS_WAY_HIGHWAYS
        keep_building = (bool(bval) and bval != "no") or wid in target_osm_ways or is_veterinary_osm_tags(tags)
        if not (keep_road or keep_building):
            continue
        refs = [int(nd.ref) for nd in w.nodes]
        if len(refs) < 2:
            continue
        raw_ways[wid] = (tags, refs)
        needed_node_ids.update(refs)

    # Libera explicitamente FileProcessor + IdTracker C++ antes dos próximos filtros
    del fp_ways
    del tracker
    gc.collect()

    fp_rels = (
        osmium.FileProcessor(str(pbf_path))
        .with_filter(osmium.filter.EntityFilter(osmium.osm.RELATION))
        .with_filter(osmium.filter.EmptyTagFilter())
        .with_filter(osmium.filter.KeyFilter("building", "amenity", "healthcare", "veterinary", "type"))
    )
    for rel in fp_rels:
        rid = int(rel.id)
        tags = _filter_tags(rel.tags)
        rel_type = (tags.get("type") or "").strip().lower()
        if rel_type in {"route", "route_master", "boundary", "public_transport", "waterway", "restriction"}:
            continue
        is_rel_cand = (
            rid in target_osm_rels
            or is_veterinary_osm_tags(tags)
            or (rel_type in {"multipolygon", "building", "site"} and bool(tags.get("building") or tags.get("addr:housenumber")))
        )
        if not is_rel_cand:
            continue

        members: List[Tuple[str, int, str]] = []
        touches_roi = rid in target_osm_rels
        for m in rel.members:
            m_ref = int(m.ref)
            m_role = (m.role or "").strip().lower()
            members.append((m.type, m_ref, m_role))
            if m.type == "w" and m_ref in raw_ways:
                touches_roi = True
            elif m.type == "n" and (m_ref in store.entrances or m_ref in store.vet_osm_nodes):
                touches_roi = True
        if not touches_roi:
            continue

        scanned_relations += 1
        raw_relations.append((rid, tags, members))
        for m_type, m_ref, m_role in members:
            if m_type == "w" and m_ref not in raw_ways and m_role in {"outer", "", "outline", "building"}:
                missing_rel_way_ids.add(m_ref)
            elif m_type == "n" and m_ref not in store.entrances and m_role in {"entrance", "main_entrance"}:
                needed_node_ids.add(m_ref)

    if missing_rel_way_ids:
        fp_mw = (
            osmium.FileProcessor(str(pbf_path))
            .with_filter(osmium.filter.EntityFilter(osmium.osm.WAY))
            .with_filter(osmium.filter.IdFilter(missing_rel_way_ids))
        )
        for w in fp_mw:
            refs = [int(nd.ref) for nd in w.nodes]
            if len(refs) >= 2:
                raw_ways[int(w.id)] = (_filter_tags(w.tags), refs)
                needed_node_ids.update(refs)
        del fp_mw
        gc.collect()

    # -------------------------------------------------------------------------
    # Passagem 4 (C++ IdFilter(needed_node_ids)): resolve coordenadas somente dos vértices necessários
    # -------------------------------------------------------------------------
    node_coords: Dict[int, Tuple[float, float]] = {
        nid: (e.lat, e.lon) for nid, e in store.entrances.items()
    }
    for nid, (lat, lon, _) in store.vet_osm_nodes.items():
        node_coords[nid] = (lat, lon)

    unresolved_nodes = needed_node_ids.difference(node_coords.keys())
    if unresolved_nodes:
        # Resolve em lotes de até 500k IDs (ou via IdFilter dedicado) garantindo liberação de memória
        fp_nc = (
            osmium.FileProcessor(str(pbf_path))
            .with_filter(osmium.filter.EntityFilter(osmium.osm.NODE))
            .with_filter(osmium.filter.IdFilter(unresolved_nodes))
        )
        for n in fp_nc:
            if n.location.valid():
                node_coords[int(n.id)] = (float(n.location.lat), float(n.location.lon))
        del fp_nc
        del unresolved_nodes
        gc.collect()

    # Materializa ways de edifícios e vias conectadas diretamente às entradas
    buildings_by_way_id: Dict[int, OsmBuilding] = {}
    access_endpoint_nodes: Set[int] = set()

    for wid, (tags, refs) in raw_ways.items():
        coords_lonlat: List[Tuple[float, float]] = []
        valid_refs: List[int] = []
        for nid in refs:
            pt = node_coords.get(nid)
            if pt is not None:
                coords_lonlat.append((pt[1], pt[0]))
                valid_refs.append(nid)
        if len(coords_lonlat) < 2:
            continue

        highway_val = (tags.get("highway") or "").strip().lower()
        building_val = (tags.get("building") or "").strip().lower()
        is_vet_way = wid in target_osm_ways or is_veterinary_osm_tags(tags)

        # 1) Rede viária diretamente ligada a entradas/acessos
        if highway_val and (highway_val in PUBLIC_ROAD_HIGHWAYS or highway_val in ACCESS_WAY_HIGHWAYS):
            is_pub = highway_val in PUBLIC_ROAD_HIGHWAYS
            is_acc = highway_val in ACCESS_WAY_HIGHWAYS
            store.roads[wid] = OsmRoadWay(
                osm_id=wid,
                highway=highway_val,
                name=(tags.get("name") or "").strip(),
                is_public_road=is_pub,
                is_access_way=is_acc,
                coords_lonlat=coords_lonlat,
                node_ids=valid_refs,
            )
            for nid in valid_refs:
                if nid in store.entrances and wid not in store.entrances[nid].road_way_ids:
                    store.entrances[nid].road_way_ids.append(wid)
            if is_acc:
                # Apenas nós extremos do caminho de acesso (onde encontra a via pública)
                access_endpoint_nodes.add(valid_refs[0])
                access_endpoint_nodes.add(valid_refs[-1])

        # 2) Polígono de edifício ou área veterinária fechada
        if (building_val and building_val != "no") or is_vet_way:
            if len(coords_lonlat) >= 4 and coords_lonlat[0] == coords_lonlat[-1]:
                ent_ids: List[int] = []
                for nid in valid_refs:
                    if nid in store.entrances:
                        ent_ids.append(nid)
                        if wid not in store.entrances[nid].building_way_ids:
                            store.entrances[nid].building_way_ids.append(wid)
                clat, clon = _polygon_centroid(coords_lonlat)
                buildings_by_way_id[wid] = OsmBuilding(
                    osm_id=wid,
                    osm_type="way",
                    tags=tags,
                    ring_lonlat=coords_lonlat,
                    node_ids=valid_refs,
                    entrance_node_ids=list(dict.fromkeys(ent_ids)),
                    centroid_lat=clat,
                    centroid_lon=clon,
                )

    # -------------------------------------------------------------------------
    # Passagem 5 (1 salto C++): resolve vias públicas onde desembocam footways/services das entradas
    # -------------------------------------------------------------------------
    if access_endpoint_nodes:
        road_tracker = osmium.IdTracker()
        for nid in access_endpoint_nodes:
            road_tracker.add_node(nid)
        road_tracker.complete_forward_references(str(pbf_path), relation_depth=0)
        extra_road_ways: Dict[int, Tuple[Dict[str, str], List[int]]] = {}
        extra_node_ids: Set[int] = set()
        fp_rw = (
            osmium.FileProcessor(str(pbf_path))
            .with_filter(osmium.filter.EntityFilter(osmium.osm.WAY))
            .with_filter(road_tracker.id_filter())
            .with_filter(osmium.filter.KeyFilter("highway"))
        )
        for w in fp_rw:
            wid = int(w.id)
            if wid in store.roads:
                continue
            tags = _filter_tags(w.tags)
            hw = (tags.get("highway") or "").strip().lower()
            if hw in PUBLIC_ROAD_HIGHWAYS:
                refs = [int(nd.ref) for nd in w.nodes]
                extra_road_ways[wid] = (tags, refs)
                for r in refs:
                    if r not in node_coords:
                        extra_node_ids.add(r)
        del fp_rw
        del road_tracker
        gc.collect()

        if extra_node_ids:
            fp_rn = (
                osmium.FileProcessor(str(pbf_path))
                .with_filter(osmium.filter.EntityFilter(osmium.osm.NODE))
                .with_filter(osmium.filter.IdFilter(extra_node_ids))
            )
            for n in fp_rn:
                if n.location.valid():
                    node_coords[int(n.id)] = (float(n.location.lat), float(n.location.lon))
            del fp_rn
            del extra_node_ids
            gc.collect()

        for wid, (tags, refs) in extra_road_ways.items():
            coords_lonlat = [(node_coords[r][1], node_coords[r][0]) for r in refs if r in node_coords]
            valid_refs = [r for r in refs if r in node_coords]
            if len(coords_lonlat) >= 2:
                store.roads[wid] = OsmRoadWay(
                    osm_id=wid,
                    highway=(tags.get("highway") or "").strip().lower(),
                    name=(tags.get("name") or "").strip(),
                    is_public_road=True,
                    is_access_way=False,
                    coords_lonlat=coords_lonlat,
                    node_ids=valid_refs,
                )

    # Materializa relations relevantes (multipolygon / building / site)
    for rid, tags, members in raw_relations:
        rel_type = (tags.get("type") or "").strip().lower()
        is_relevant_rel = (
            rid in target_osm_rels
            or is_veterinary_osm_tags(tags)
            or rel_type in {"multipolygon", "building", "site"}
        )
        if not is_relevant_rel:
            continue

        rel_entrances: Dict[int, str] = {}
        outer_ring: List[Tuple[float, float]] = []
        outer_node_ids: List[int] = []

        for m_type, m_ref, m_role in members:
            if m_type == "n" and m_role in {"entrance", "main_entrance"}:
                if m_ref in store.entrances:
                    rel_entrances[m_ref] = m_role
                    if rid not in store.entrances[m_ref].relation_ids:
                        store.entrances[m_ref].relation_ids.append(rid)
                    store.entrances[m_ref].relation_roles.append(m_role)
            elif m_type == "w" and m_role in {"outer", "", "outline", "building"} and not outer_ring:
                if m_ref in buildings_by_way_id:
                    bway = buildings_by_way_id[m_ref]
                    outer_ring = list(bway.ring_lonlat)
                    outer_node_ids = list(bway.node_ids)
                    for eid in bway.entrance_node_ids:
                        rel_entrances.setdefault(eid, "vertex")
                elif m_ref in raw_ways:
                    _, refs = raw_ways[m_ref]
                    pts = [(node_coords[r][1], node_coords[r][0]) for r in refs if r in node_coords]
                    if len(pts) >= 4 and pts[0] == pts[-1]:
                        outer_ring = pts
                        outer_node_ids = [r for r in refs if r in node_coords]
                        for r in outer_node_ids:
                            if r in store.entrances:
                                rel_entrances.setdefault(r, "vertex")

        if outer_ring:
            clat, clon = _polygon_centroid(outer_ring)
            store.buildings.append(
                OsmBuilding(
                    osm_id=rid,
                    osm_type="relation",
                    tags=tags,
                    ring_lonlat=outer_ring,
                    node_ids=outer_node_ids,
                    entrance_node_ids=list(rel_entrances.keys()),
                    relation_entrance_roles=rel_entrances,
                    centroid_lat=clat,
                    centroid_lon=clon,
                )
            )
        if rel_entrances:
            store.relation_links[rid] = {"tags": tags, "entrances": rel_entrances}

    store.buildings.extend(buildings_by_way_id.values())
    store.finalize_topology()

    elapsed = round(time.perf_counter() - t0, 2)
    store.stats = {
        "pbf_path": str(pbf_path),
        "pbf_size_bytes": pbf_path.stat().st_size if pbf_path.exists() else 0,
        "pbf_mtime": int(pbf_path.stat().st_mtime) if pbf_path.exists() else 0,
        "extraction_engine": "pyosmium_id_tracker_cpp",
        "establishment_count": len(establishments),
        "roi_cells": len(roi_cells),
        "scanned_tagged_nodes": scanned_nodes,
        "matched_ways": scanned_ways,
        "matched_relations": scanned_relations,
        "extracted_entrances": len(store.entrances),
        "extracted_buildings": len(store.buildings),
        "extracted_roads": len(store.roads),
        "extracted_vet_nodes": len(store.vet_osm_nodes),
        "extracted_relation_links": len(store.relation_links),
        "extraction_seconds": elapsed,
    }
    return store


def save_evidence_cache_duckdb(store: OsmEvidenceStore, db_path: Path) -> None:
    """Persiste as evidências OSM extraídas em DuckDB via carga em lote (transação única)."""
    import pandas as pd

    db_path.parent.mkdir(parents=True, exist_ok=True)
    for stale in (db_path, Path(str(db_path) + ".wal")):
        if stale.exists():
            stale.unlink()

    con = duckdb.connect(str(db_path))
    try:
        con.execute("BEGIN TRANSACTION")

        meta_df = pd.DataFrame(
            [{"k": str(k), "v": json.dumps(v, ensure_ascii=False)} for k, v in store.stats.items()],
            columns=["k", "v"],
        )
        con.register("meta_df", meta_df)
        con.execute("CREATE TABLE meta AS SELECT CAST(k AS VARCHAR) AS k, CAST(v AS VARCHAR) AS v FROM meta_df")

        ent_df = pd.DataFrame(
            [
                {
                    "osm_id": e.osm_id,
                    "lat": e.lat,
                    "lon": e.lon,
                    "entry_type": e.entry_type.value,
                    "is_explicit_entrance": e.is_explicit_entrance,
                    "tags_json": json.dumps(e.tags, ensure_ascii=False),
                    "building_way_ids_json": json.dumps(e.building_way_ids),
                    "road_way_ids_json": json.dumps(e.road_way_ids),
                    "relation_ids_json": json.dumps(e.relation_ids),
                    "relation_roles_json": json.dumps(e.relation_roles),
                }
                for e in store.entrances.values()
            ],
            columns=[
                "osm_id", "lat", "lon", "entry_type", "is_explicit_entrance",
                "tags_json", "building_way_ids_json", "road_way_ids_json",
                "relation_ids_json", "relation_roles_json",
            ],
        )
        con.register("ent_df", ent_df)
        con.execute(
            """
            CREATE TABLE entrances AS
            SELECT
                CAST(osm_id AS BIGINT) AS osm_id,
                CAST(lat AS DOUBLE) AS lat,
                CAST(lon AS DOUBLE) AS lon,
                CAST(entry_type AS VARCHAR) AS entry_type,
                CAST(is_explicit_entrance AS BOOLEAN) AS is_explicit_entrance,
                CAST(tags_json AS VARCHAR) AS tags_json,
                CAST(building_way_ids_json AS VARCHAR) AS building_way_ids_json,
                CAST(road_way_ids_json AS VARCHAR) AS road_way_ids_json,
                CAST(relation_ids_json AS VARCHAR) AS relation_ids_json,
                CAST(relation_roles_json AS VARCHAR) AS relation_roles_json
            FROM ent_df
            """
        )

        bld_df = pd.DataFrame(
            [
                {
                    "osm_type": b.osm_type,
                    "osm_id": b.osm_id,
                    "centroid_lat": b.centroid_lat,
                    "centroid_lon": b.centroid_lon,
                    "tags_json": json.dumps(b.tags, ensure_ascii=False),
                    "ring_json": json.dumps([[round(x, 7), round(y, 7)] for x, y in b.ring_lonlat]),
                    "node_ids_json": json.dumps(b.node_ids),
                    "entrance_node_ids_json": json.dumps(b.entrance_node_ids),
                    "relation_entrance_roles_json": json.dumps({str(k): v for k, v in b.relation_entrance_roles.items()}),
                }
                for b in store.buildings
            ],
            columns=[
                "osm_type", "osm_id", "centroid_lat", "centroid_lon",
                "tags_json", "ring_json", "node_ids_json",
                "entrance_node_ids_json", "relation_entrance_roles_json",
            ],
        )
        con.register("bld_df", bld_df)
        con.execute(
            """
            CREATE TABLE buildings AS
            SELECT
                CAST(osm_type AS VARCHAR) AS osm_type,
                CAST(osm_id AS BIGINT) AS osm_id,
                CAST(centroid_lat AS DOUBLE) AS centroid_lat,
                CAST(centroid_lon AS DOUBLE) AS centroid_lon,
                CAST(tags_json AS VARCHAR) AS tags_json,
                CAST(ring_json AS VARCHAR) AS ring_json,
                CAST(node_ids_json AS VARCHAR) AS node_ids_json,
                CAST(entrance_node_ids_json AS VARCHAR) AS entrance_node_ids_json,
                CAST(relation_entrance_roles_json AS VARCHAR) AS relation_entrance_roles_json
            FROM bld_df
            """
        )

        road_df = pd.DataFrame(
            [
                {
                    "osm_id": r.osm_id,
                    "highway": r.highway,
                    "name": r.name,
                    "is_public_road": r.is_public_road,
                    "is_access_way": r.is_access_way,
                    "coords_json": json.dumps([[round(x, 7), round(y, 7)] for x, y in r.coords_lonlat]),
                    "node_ids_json": json.dumps(r.node_ids),
                }
                for r in store.roads.values()
            ],
            columns=["osm_id", "highway", "name", "is_public_road", "is_access_way", "coords_json", "node_ids_json"],
        )
        con.register("road_df", road_df)
        con.execute(
            """
            CREATE TABLE roads AS
            SELECT
                CAST(osm_id AS BIGINT) AS osm_id,
                CAST(highway AS VARCHAR) AS highway,
                CAST(name AS VARCHAR) AS name,
                CAST(is_public_road AS BOOLEAN) AS is_public_road,
                CAST(is_access_way AS BOOLEAN) AS is_access_way,
                CAST(coords_json AS VARCHAR) AS coords_json,
                CAST(node_ids_json AS VARCHAR) AS node_ids_json
            FROM road_df
            """
        )

        vet_df = pd.DataFrame(
            [
                {"osm_id": nid, "lat": lat, "lon": lon, "tags_json": json.dumps(tags, ensure_ascii=False)}
                for nid, (lat, lon, tags) in store.vet_osm_nodes.items()
            ],
            columns=["osm_id", "lat", "lon", "tags_json"],
        )
        con.register("vet_df", vet_df)
        con.execute(
            """
            CREATE TABLE vet_nodes AS
            SELECT
                CAST(osm_id AS BIGINT) AS osm_id,
                CAST(lat AS DOUBLE) AS lat,
                CAST(lon AS DOUBLE) AS lon,
                CAST(tags_json AS VARCHAR) AS tags_json
            FROM vet_df
            """
        )
        con.execute("COMMIT")
    finally:
        con.close()


def load_evidence_cache_duckdb(db_path: Path, pbf_path: Optional[Path] = None) -> Optional[OsmEvidenceStore]:
    """Carrega evidências OSM do cache DuckDB se existir e estiver compatível com o PBF."""
    if not db_path.exists():
        return None

    con = duckdb.connect(str(db_path), read_only=True)
    try:
        meta = {k: json.loads(v) for k, v in con.execute("SELECT k, v FROM meta").fetchall()}
        if pbf_path is not None and pbf_path.exists():
            if int(meta.get("pbf_size_bytes", -1)) != pbf_path.stat().st_size:
                return None

        store = OsmEvidenceStore(stats=meta)

        for row in con.execute("SELECT * FROM entrances").fetchall():
            store.entrances[int(row[0])] = OsmEntrance(
                osm_id=int(row[0]),
                lat=float(row[1]),
                lon=float(row[2]),
                entry_type=EntryType(row[3]),
                is_explicit_entrance=bool(row[4]),
                tags=json.loads(row[5]),
                building_way_ids=json.loads(row[6]),
                road_way_ids=json.loads(row[7]),
                relation_ids=json.loads(row[8]),
                relation_roles=json.loads(row[9]),
            )

        for row in con.execute("SELECT * FROM buildings").fetchall():
            roles_raw = json.loads(row[8])
            store.buildings.append(
                OsmBuilding(
                    osm_type=str(row[0]),
                    osm_id=int(row[1]),
                    centroid_lat=float(row[2]),
                    centroid_lon=float(row[3]),
                    tags=json.loads(row[4]),
                    ring_lonlat=[(float(p[0]), float(p[1])) for p in json.loads(row[5])],
                    node_ids=json.loads(row[6]),
                    entrance_node_ids=json.loads(row[7]),
                    relation_entrance_roles={int(k): v for k, v in roles_raw.items()},
                )
            )

        for row in con.execute("SELECT * FROM roads").fetchall():
            store.roads[int(row[0])] = OsmRoadWay(
                osm_id=int(row[0]),
                highway=str(row[1]),
                name=str(row[2]),
                is_public_road=bool(row[3]),
                is_access_way=bool(row[4]),
                coords_lonlat=[(float(p[0]), float(p[1])) for p in json.loads(row[5])],
                node_ids=json.loads(row[6]),
            )

        for row in con.execute("SELECT * FROM vet_nodes").fetchall():
            store.vet_osm_nodes[int(row[0])] = (float(row[1]), float(row[2]), json.loads(row[3]))

        return store
    except Exception:
        return None
    finally:
        con.close()
