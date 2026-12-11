"""Suíte de testes automatizados do Módulo de Calibração Geográfica por Entrada Física do BuscaVet."""

from __future__ import annotations

import csv
import json
import sys
from pathlib import Path

import pytest

ROOT_DIR = Path(__file__).resolve().parent.parent
SCRIPTS_DIR = ROOT_DIR / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from geo_calibration.audit_exporter import build_audit_geojson_layers, export_audit_visual_assets
from geo_calibration.calibration_engine import (
    generate_reports,
    neutralize_spreadsheet_formula,
    run_calibration_simulation,
    write_audit_base_csv,
    write_candidates_csv,
)
from geo_calibration.models import (
    CalibrationConfig,
    EntryType,
    EstablishmentRecord,
    GeoPrecisionLevel,
    GeoStatus,
    OsmBuilding,
    OsmEntrance,
    OsmRoadWay,
)
from geo_calibration.normalization import haversine_meters
from geo_calibration.osm_evidence_extractor import OsmEvidenceStore, classify_osm_entry_type
from geo_calibration.publication import (
    apply_manual_reviews,
    load_history,
    publish_calibration,
    rollback_publication,
    sha256_file,
)
from geo_calibration.spatial_matcher import SpatialEvidenceIndex, calibrate_establishment


def _make_est(**overrides) -> EstablishmentRecord:
    base = dict(
        id="40012345678000199",
        id_interno="BV-CNPJ-12345678000199",
        osm_id=None,
        osm_type="",
        external_id="rfb:cnpj:12345678000199",
        cnpj="12345678000199",
        nome="Clínica Veterinária Aurora",
        tipo="CLINIC",
        endereco="Rua das Palmeiras, 100 - Centro",
        bairro="Centro",
        municipio="Campinas",
        uf="SP",
        regiao="Sudeste",
        cep="13010-000",
        latitude_original=-22.90500,
        longitude_original=-47.06000,
        precisao_geografica="ENDERECO_EXATO",
        fonte="Receita Federal (CNPJ 2026-11) + IBGE CNEFE",
        status_verificacao="RFB_CNPJ_ATIVO",
        logradouro="RUA DAS PALMEIRAS",
        numero="100",
        cnefe_precisao="numero",
        raw_row={
            "id": "40012345678000199",
            "id_interno": "BV-CNPJ-12345678000199",
            "cnpj": "12345678000199",
            "nome": "Clínica Veterinária Aurora",
            "uf": "SP",
            "municipio": "Campinas",
            "latitude": "-22.9050000",
            "longitude": "-47.0600000",
            "precisao_geografica": "ENDERECO_EXATO",
            "fonte": "Receita Federal (CNPJ 2026-11) + IBGE CNEFE",
        },
    )
    base.update(overrides)
    return EstablishmentRecord(**base)


def _square_building(
    osm_id: int,
    center_lat: float,
    center_lon: float,
    half_deg: float = 0.00010,
    tags: dict | None = None,
    entrance_ids: list[int] | None = None,
    osm_type: str = "way",
    relation_roles: dict[int, str] | None = None,
) -> OsmBuilding:
    ring = [
        (center_lon - half_deg, center_lat - half_deg),
        (center_lon + half_deg, center_lat - half_deg),
        (center_lon + half_deg, center_lat + half_deg),
        (center_lon - half_deg, center_lat + half_deg),
        (center_lon - half_deg, center_lat - half_deg),
    ]
    return OsmBuilding(
        osm_id=osm_id,
        osm_type=osm_type,
        tags=tags or {"building": "yes"},
        ring_lonlat=ring,
        node_ids=list(entrance_ids or []),
        entrance_node_ids=list(entrance_ids or []),
        relation_entrance_roles=relation_roles or {},
        centroid_lat=center_lat,
        centroid_lon=center_lon,
    )


# ---------------------------------------------------------------------------
# 1. Associação correta de entrada
# ---------------------------------------------------------------------------


def test_tier1_explicit_osm_entrance_node_confirmed():
    """Nó OSM do próprio estabelecimento com entrance=main deve ser CONFIRMED_ENTRY."""
    ent = OsmEntrance(
        osm_id=9001,
        lat=-22.90500,
        lon=-47.06000,
        tags={"amenity": "veterinary", "entrance": "main", "name": "Clínica Aurora"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        road_way_ids=[5001],
    )
    road = OsmRoadWay(
        osm_id=5001,
        highway="residential",
        name="Rua das Palmeiras",
        is_public_road=True,
        is_access_way=False,
        coords_lonlat=[(-47.0602, -22.90505), (-47.0598, -22.90505)],
        node_ids=[9001],
    )
    store = OsmEvidenceStore(entrances={9001: ent}, roads={5001: road})
    index = SpatialEvidenceIndex(store)

    est = _make_est(osm_id=9001, osm_type="node", precisao_geografica="OSM_EXATO")
    dec = calibrate_establishment(est, index, CalibrationConfig())

    assert dec.geo_status == GeoStatus.CONFIRMED_ENTRY
    assert dec.entry_verified is True
    assert dec.entry_type == EntryType.MAIN_ENTRANCE
    assert dec.geo_precision_level == GeoPrecisionLevel.ENTRANCE_EXACT
    assert dec.road_connected is True
    assert dec.distance_from_original_meters == 0.0
    assert dec.latitude_active == est.latitude_original


def test_tier2_building_vertex_entrance_confirmed_with_road_connectivity():
    """Entrada no vértice do edifício correspondente conectada à via pública -> CONFIRMED_ENTRY."""
    # Edifício centrado em (-22.90500, -47.06000); entrada principal na fachada sul (-22.90510, -47.06000)
    ent = OsmEntrance(
        osm_id=9101,
        lat=-22.90510,
        lon=-47.06000,
        tags={"entrance": "main"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7101],
    )
    b = _square_building(
        osm_id=7101,
        center_lat=-22.90500,
        center_lon=-47.06000,
        half_deg=0.00010,
        tags={"building": "yes", "addr:street": "Rua das Palmeiras", "addr:housenumber": "100"},
        entrance_ids=[9101],
    )
    road = OsmRoadWay(
        osm_id=5101,
        highway="residential",
        name="Rua das Palmeiras",
        is_public_road=True,
        is_access_way=False,
        coords_lonlat=[(-47.06030, -22.90518), (-47.05970, -22.90518)],
        node_ids=[1, 2],
    )
    store = OsmEvidenceStore(entrances={9101: ent}, buildings=[b], roads={5101: road})
    index = SpatialEvidenceIndex(store)

    est = _make_est()
    dec = calibrate_establishment(est, index, CalibrationConfig())

    assert dec.geo_status == GeoStatus.CONFIRMED_ENTRY
    assert dec.entry_verified is True
    assert dec.entry_type == EntryType.MAIN_ENTRANCE
    assert dec.selected_entrance_osm_id == 9101
    assert dec.associated_building_osm_id == 7101
    assert dec.road_connected is True
    assert dec.nearest_road_name == "Rua das Palmeiras"
    assert 8.0 < dec.distance_from_original_meters < 15.0
    # Nunca desloca para a rua (-22.90518); posiciona na entrada do edifício (-22.90510)
    assert abs(dec.latitude_calibrated - (-22.90510)) < 1e-6
    # Modo simulação preserva latitude_active == latitude_original
    assert dec.latitude_active == est.latitude_original


def test_tier3_property_gate_connected_to_road_estimated():
    """Portão de acesso (barrier=lift_gate) conectado à via -> ESTIMATED_ENTRY + VEHICLE_ACCESS."""
    gate = OsmEntrance(
        osm_id=9201,
        lat=-22.90515,
        lon=-47.06000,
        tags={"barrier": "lift_gate"},
        entry_type=classify_osm_entry_type({"barrier": "lift_gate"}, connected_road_highways=["service"]),
        is_explicit_entrance=False,
        road_way_ids=[5202],
    )
    b = _square_building(
        osm_id=7201,
        center_lat=-22.90500,
        center_lon=-47.06000,
        tags={"building": "yes", "addr:street": "Rua das Palmeiras", "addr:housenumber": "100"},
    )
    access_way = OsmRoadWay(
        osm_id=5202,
        highway="service",
        name="",
        is_public_road=False,
        is_access_way=True,
        coords_lonlat=[(-47.06000, -22.90515), (-47.06000, -22.90525)],
        node_ids=[9201, 8888],
    )
    pub_road = OsmRoadWay(
        osm_id=5201,
        highway="tertiary",
        name="Rua das Palmeiras",
        is_public_road=True,
        is_access_way=False,
        coords_lonlat=[(-47.06050, -22.90525), (-47.05950, -22.90525)],
        node_ids=[8887, 8888, 8889],
    )
    store = OsmEvidenceStore(entrances={9201: gate}, buildings=[b], roads={5201: pub_road, 5202: access_way})
    index = SpatialEvidenceIndex(store)

    dec = calibrate_establishment(_make_est(), index, CalibrationConfig())

    assert dec.geo_status == GeoStatus.ESTIMATED_ENTRY
    assert dec.entry_verified is False
    assert dec.entry_type == EntryType.VEHICLE_ACCESS
    assert dec.geo_source == "OSM_PROPERTY_ACCESS"
    assert dec.road_connected is True


# ---------------------------------------------------------------------------
# 2. Rejeição de entradas de imóveis vizinhos
# ---------------------------------------------------------------------------


def test_rejects_neighbor_building_with_different_housenumber():
    """Entrada em imóvel vizinho com número predial diferente (102 vs 100) deve ser rejeitada."""
    neighbor_ent = OsmEntrance(
        osm_id=9301,
        lat=-22.90510,
        lon=-47.06000,
        tags={"entrance": "main", "addr:street": "Rua das Palmeiras", "addr:housenumber": "102"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7301],
    )
    neighbor_b = _square_building(
        osm_id=7301,
        center_lat=-22.90500,
        center_lon=-47.06000,
        tags={"building": "yes", "addr:street": "Rua das Palmeiras", "addr:housenumber": "102"},
        entrance_ids=[9301],
    )
    store = OsmEvidenceStore(entrances={9301: neighbor_ent}, buildings=[neighbor_b])
    dec = calibrate_establishment(_make_est(numero="100"), SpatialEvidenceIndex(store), CalibrationConfig())

    assert dec.geo_status == GeoStatus.ADDRESS_LOCATION
    assert dec.latitude_calibrated is None
    assert dec.rejected_candidate_count >= 1
    assert any("HOUSENUMBER_CONFLICT" in c.rejection_reason for c in dec.candidates)


def test_rejects_neighbor_business_entrance_on_same_building():
    """Entrada de outro comércio (padaria) não deve ser associada à clínica veterinária."""
    bakery_ent = OsmEntrance(
        osm_id=9302,
        lat=-22.90510,
        lon=-47.06000,
        tags={"entrance": "main", "shop": "bakery", "name": "Padaria Pão Quente"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7302],
    )
    b = _square_building(
        osm_id=7302,
        center_lat=-22.90500,
        center_lon=-47.06000,
        tags={"building": "yes"},
        entrance_ids=[9302],
    )
    store = OsmEvidenceStore(entrances={9302: bakery_ent}, buildings=[b])
    dec = calibrate_establishment(_make_est(), SpatialEvidenceIndex(store), CalibrationConfig())

    assert dec.geo_status == GeoStatus.ADDRESS_LOCATION
    assert dec.latitude_calibrated is None
    assert any("NEIGHBOR_BUSINESS_CONFLICT" in c.rejection_reason for c in dec.candidates)


def test_does_not_associate_nearby_building_by_proximity_alone():
    """Edifício vizinho a 22m sem contenção e sem correspondência de endereço nunca é associado."""
    ent = OsmEntrance(
        osm_id=9303,
        lat=-22.90520,
        lon=-47.06020,
        tags={"entrance": "main"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7303],
    )
    neighbor_b = _square_building(
        osm_id=7303,
        center_lat=-22.90520,
        center_lon=-47.06025,
        half_deg=0.00006,
        tags={"building": "yes"},
        entrance_ids=[9303],
    )
    store = OsmEvidenceStore(entrances={9303: ent}, buildings=[neighbor_b])
    dec = calibrate_establishment(_make_est(), SpatialEvidenceIndex(store), CalibrationConfig())

    assert dec.geo_status == GeoStatus.ADDRESS_LOCATION
    assert dec.latitude_calibrated is None


def test_coarse_origin_never_associates_by_random_containment():
    """Coordenada aproximada de bairro/município não associa a edifício aleatório por contenção."""
    ent = OsmEntrance(
        osm_id=9304,
        lat=-22.90510,
        lon=-47.06000,
        tags={"entrance": "main"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7304],
    )
    random_b = _square_building(
        osm_id=7304,
        center_lat=-22.90500,
        center_lon=-47.06000,
        tags={"building": "yes"},
        entrance_ids=[9304],
    )
    store = OsmEvidenceStore(entrances={9304: ent}, buildings=[random_b])
    est = _make_est(precisao_geografica="BAIRRO_CNEFE", cnefe_precisao="localidade")
    dec = calibrate_establishment(est, SpatialEvidenceIndex(store), CalibrationConfig())

    assert dec.geo_status == GeoStatus.ORIGINAL_LOCATION
    assert dec.latitude_calibrated is None


# ---------------------------------------------------------------------------
# 3. Múltiplas entradas e ambiguidade
# ---------------------------------------------------------------------------


def test_multiple_entrances_prefers_main_over_service():
    """Quando há entrada principal e de serviço no mesmo edifício, seleciona MAIN_ENTRANCE."""
    ent_main = OsmEntrance(
        osm_id=9401,
        lat=-22.90510,
        lon=-47.06000,
        tags={"entrance": "main"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7401],
    )
    ent_service = OsmEntrance(
        osm_id=9402,
        lat=-22.90490,
        lon=-47.06000,
        tags={"entrance": "service"},
        entry_type=EntryType.SECONDARY_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7401],
    )
    b = _square_building(
        osm_id=7401,
        center_lat=-22.90500,
        center_lon=-47.06000,
        tags={"building": "yes", "addr:street": "Rua das Palmeiras", "addr:housenumber": "100"},
        entrance_ids=[9401, 9402],
    )
    store = OsmEvidenceStore(entrances={9401: ent_main, 9402: ent_service}, buildings=[b])
    dec = calibrate_establishment(_make_est(), SpatialEvidenceIndex(store), CalibrationConfig())

    assert dec.geo_status == GeoStatus.CONFIRMED_ENTRY
    assert dec.selected_entrance_osm_id == 9401
    assert dec.entry_type == EntryType.MAIN_ENTRANCE
    assert dec.candidate_count == 2


def test_multiple_equivalent_entrances_classified_as_manual_review():
    """Duas entradas genéricas equivalentes separadas > 5m -> MANUAL_REVIEW."""
    ent_a = OsmEntrance(
        osm_id=9411,
        lat=-22.90510,
        lon=-47.06008,
        tags={"entrance": "yes"},
        entry_type=EntryType.UNIDENTIFIED_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7411],
    )
    ent_b = OsmEntrance(
        osm_id=9412,
        lat=-22.90510,
        lon=-47.05992,
        tags={"entrance": "yes"},
        entry_type=EntryType.UNIDENTIFIED_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7411],
    )
    b = _square_building(
        osm_id=7411,
        center_lat=-22.90500,
        center_lon=-47.06000,
        tags={"building": "yes", "addr:street": "Rua das Palmeiras", "addr:housenumber": "100"},
        entrance_ids=[9411, 9412],
    )
    store = OsmEvidenceStore(entrances={9411: ent_a, 9412: ent_b}, buildings=[b])
    dec = calibrate_establishment(_make_est(), SpatialEvidenceIndex(store), CalibrationConfig())

    assert dec.geo_status == GeoStatus.MANUAL_REVIEW
    assert dec.entry_verified is False
    assert dec.calibration_method == "AMBIGUOUS_MULTIPLE_ENTRANCES"
    assert dec.candidate_count == 2


# ---------------------------------------------------------------------------
# 4. Ausência de entrada, cálculo de deslocamento e limites
# ---------------------------------------------------------------------------


def test_no_entrance_never_claims_confirmed_from_address_only():
    """Sem entrada física mapeada, CNEFE exato -> ADDRESS_LOCATION; aproximado -> ORIGINAL_LOCATION."""
    empty_index = SpatialEvidenceIndex(OsmEvidenceStore())
    cfg = CalibrationConfig()

    dec_exact = calibrate_establishment(_make_est(precisao_geografica="ENDERECO_EXATO", cnefe_precisao="numero"), empty_index, cfg)
    assert dec_exact.geo_status == GeoStatus.ADDRESS_LOCATION
    assert dec_exact.entry_verified is False
    assert dec_exact.entry_type == EntryType.NONE
    assert dec_exact.geo_precision_level == GeoPrecisionLevel.ADDRESS_EXACT

    dec_approx = calibrate_establishment(_make_est(precisao_geografica="NUMERO_APROXIMADO", cnefe_precisao="numero_aproximado"), empty_index, cfg)
    assert dec_approx.geo_status == GeoStatus.ORIGINAL_LOCATION
    assert dec_approx.entry_verified is False
    assert dec_approx.geo_precision_level == GeoPrecisionLevel.ADDRESS_APPROXIMATE


def test_haversine_displacement_and_threshold_guardrail():
    """Valida cálculo Haversine e bloqueio de deslocamento acima do limite seguro."""
    # ~111.19 m por 0.001° de latitude
    dist = haversine_meters(-22.90500, -47.06000, -22.90600, -47.06000)
    assert 110.5 <= dist <= 112.0

    # Candidato a ~95m (> max_estimated_displacement_m=85m) sem vínculo direto por osm_id -> MANUAL_REVIEW
    far_ent = OsmEntrance(
        osm_id=9501,
        lat=-22.90585,
        lon=-47.06000,
        tags={"entrance": "main", "addr:street": "Rua das Palmeiras", "addr:housenumber": "100"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
    )
    store = OsmEvidenceStore(entrances={9501: far_ent})
    cfg = CalibrationConfig(search_radius_m=120.0, max_estimated_displacement_m=85.0)
    dec = calibrate_establishment(_make_est(), SpatialEvidenceIndex(store), cfg)

    assert dec.geo_status == GeoStatus.MANUAL_REVIEW
    assert dec.calibration_method == "DISPLACEMENT_EXCEEDS_THRESHOLD"
    assert dec.distance_from_original_meters > 85.0


# ---------------------------------------------------------------------------
# 5. Preservação de originais, publicação controlada, revisão manual, rollback e integridade
# ---------------------------------------------------------------------------


def test_simulation_publish_manual_review_rollback_and_audit_assets(tmp_path: Path):
    """Testa ponta a ponta: simulação -> revisão manual -> publicação -> rollback -> integridade."""
    ent_conf = OsmEntrance(
        osm_id=9601,
        lat=-22.90510,
        lon=-47.06000,
        tags={"entrance": "main"},
        entry_type=EntryType.MAIN_ENTRANCE,
        is_explicit_entrance=True,
        building_way_ids=[7601],
    )
    b_conf = _square_building(
        osm_id=7601,
        center_lat=-22.90500,
        center_lon=-47.06000,
        tags={"building": "yes", "addr:street": "Rua das Palmeiras", "addr:housenumber": "100"},
        entrance_ids=[9601],
    )
    road = OsmRoadWay(
        osm_id=5601,
        highway="residential",
        name="Rua das Palmeiras",
        is_public_road=True,
        is_access_way=False,
        coords_lonlat=[(-47.0604, -22.90515), (-47.0596, -22.90515)],
        node_ids=[1, 2],
    )
    store = OsmEvidenceStore(entrances={9601: ent_conf}, buildings=[b_conf], roads={5601: road})

    est1 = _make_est()
    est2 = _make_est(
        id="40099999999000100",
        id_interno="BV-CNPJ-99999999000100",
        external_id="rfb:cnpj:99999999000100",
        cnpj="99999999000100",
        nome="Clínica Sem Entrada",
        latitude_original=-23.55000,
        longitude_original=-46.63000,
        raw_row={
            "id": "40099999999000100",
            "id_interno": "BV-CNPJ-99999999000100",
            "cnpj": "99999999000100",
            "nome": "Clínica Sem Entrada",
            "uf": "SP",
            "municipio": "São Paulo",
            "latitude": "-23.5500000",
            "longitude": "-46.6300000",
            "precisao_geografica": "ENDERECO_EXATO",
            "fonte": "Receita Federal (CNPJ 2026-11) + IBGE CNEFE",
        },
    )

    # Grava base ativa inicial simulada
    active_csv = tmp_path / "buscavet_estabelecimentos.csv"
    orig_fields = list(est1.raw_row.keys())
    with active_csv.open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=orig_fields)
        w.writeheader()
        w.writerow(est1.raw_row)
        w.writerow(est2.raw_row)
    orig_sha = sha256_file(active_csv)

    # 1) Simulação
    cfg = CalibrationConfig()
    decisions = run_calibration_simulation([est1, est2], store, cfg)
    assert decisions[0].geo_status == GeoStatus.CONFIRMED_ENTRY
    assert decisions[0].latitude_active == est1.latitude_original  # Intacto na simulação
    assert decisions[1].geo_status == GeoStatus.ADDRESS_LOCATION

    candidates_csv = tmp_path / "candidates.csv"
    write_candidates_csv(candidates_csv, orig_fields, [est1, est2], decisions)
    audit_csv = tmp_path / "audit_base.csv"
    assert write_audit_base_csv(audit_csv, [est1, est2], decisions) == 1

    # Relatórios e auditoria visual multi-camadas
    summary = generate_reports(tmp_path / "reports", [est1, est2], decisions, store.stats, cfg)
    assert summary["national"]["confirmed_entry"] == 1
    assert summary["national"]["address_location"] == 1
    assert (tmp_path / "reports" / "calibration_by_uf.csv").exists()
    assert (tmp_path / "reports" / "calibration_audit_report.md").exists()
    assert (tmp_path / "reports" / "calibration_reports.xlsx").exists()

    layers = build_audit_geojson_layers([est1, est2], decisions)
    assert len(layers["original_establishments"]["features"]) == 1
    assert len(layers["associated_buildings"]["features"]) == 1
    assert len(layers["selected_entrances"]["features"]) == 1
    assert len(layers["road_network"]["features"]) == 1
    assets = export_audit_visual_assets(tmp_path / "audit", [est1, est2], decisions, summary)
    assert assets["audit_viewer_html"].exists()

    # 2) Revisão manual em est2 com coordenada customizada
    review_json = tmp_path / "review.json"
    review_json.write_text(
        json.dumps(
            {
                "decisions": [
                    {
                        "id_interno": est2.id_interno,
                        "action": "CUSTOM_ENTRANCE",
                        "latitude": -23.55005,
                        "longitude": -46.63002,
                    }
                ]
            }
        ),
        encoding="utf-8",
    )
    rev_stats = apply_manual_reviews(candidates_csv, review_json, reviewer="auditor_qa")
    assert rev_stats["custom_coords"] == 1

    # 3) Publicação controlada
    history_dir = tmp_path / "history"
    pub = publish_calibration(candidates_csv, active_csv, history_dir)
    assert pub["promoted_active_count"] == 2
    assert sha256_file(active_csv) != orig_sha

    # Verifica que latitude_original/longitude_original permanecem preservadas após publicação
    with active_csv.open("r", encoding="utf-8", newline="") as f:
        rows_after = {r["id_interno"]: r for r in csv.DictReader(f)}
    assert rows_after[est1.id_interno]["latitude_original"] == "-22.9050000"
    assert rows_after[est1.id_interno]["latitude_active"] == "-22.9051000"
    assert rows_after[est1.id_interno]["cnpj"] == "12345678000199"

    # 4) Rollback restaura exatamente o SHA-256 original
    rb = rollback_publication(active_csv, history_dir)
    assert rb["sha256_restored"] == orig_sha
    assert sha256_file(active_csv) == orig_sha

    history = load_history(history_dir)
    assert [h["event"] for h in history] == ["PUBLISH", "ROLLBACK"]


def test_invalid_brazil_coordinate_flagged_for_manual_review():
    """Coordenada fora do Brasil deve ser bloqueada e marcada como MANUAL_REVIEW."""
    est = _make_est(latitude_original=48.8566, longitude_original=2.3522)  # Paris
    dec = calibrate_establishment(est, SpatialEvidenceIndex(OsmEvidenceStore()), CalibrationConfig())
    assert dec.geo_status == GeoStatus.MANUAL_REVIEW
    assert dec.calibration_method == "INVALID_ORIGINAL_COORDINATE"


def test_audit_viewer_escapes_script_tags_uses_sri_and_avoids_innerhtml(tmp_path: Path):
    """BV-SEC-016 / BV-SEC-019: Visualizador de auditoria deve neutralizar XSS e usar SRI no MapLibre."""
    est = _make_est(nome='Clínica </script><img src=x onerror=alert(1)>', endereco='Rua =CMD|"/C calc"!A0')
    dec = calibrate_establishment(est, SpatialEvidenceIndex(OsmEvidenceStore()), CalibrationConfig())
    summary = {"national": {"confirmed_entry": 0, "estimated_entry": 0, "manual_review": 0, "address_location": 1}}

    assets = export_audit_visual_assets(tmp_path, [est], [dec], summary)
    html = assets["audit_viewer_html"].read_text(encoding="utf-8")

    assert 'integrity="sha384-' in html
    assert 'crossorigin="anonymous"' in html
    assert ".innerHTML" not in html
    assert "</script><img" not in html


def test_spreadsheet_formula_neutralization_preserves_coordinates():
    """BV-SEC-019: Neutraliza fórmulas perigosas sem alterar coordenadas numéricas negativas."""
    assert neutralize_spreadsheet_formula("=CMD|' /C calc'!A0") == "'=CMD|' /C calc'!A0"
    assert neutralize_spreadsheet_formula("+HYPERLINK(\"http://evil\")") == "'+HYPERLINK(\"http://evil\")"
    assert neutralize_spreadsheet_formula("@SUM(A1:A2)") == "'@SUM(A1:A2)"
    assert neutralize_spreadsheet_formula("-2+3") == "'-2+3"
    assert neutralize_spreadsheet_formula("-22.9050000") == "-22.9050000"
    assert neutralize_spreadsheet_formula(-22.905) == -22.905
    assert neutralize_spreadsheet_formula("Clínica Veterinária Aurora") == "Clínica Veterinária Aurora"

