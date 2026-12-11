"""Exportação de auditoria cartográfica multi-camadas (GeoJSON) e visualizador HTML interativo.

Gera camadas separadas para:
  1. Estabelecimento original (`original_establishments.geojson`)
  2. Edifício associado (`associated_buildings.geojson`)
  3. Entradas candidatas (`candidate_entrances.geojson`)
  4. Entrada selecionada (`selected_entrances.geojson`) + vetores de deslocamento (`displacement_lines.geojson`)
  5. Rede viária conectada (`road_network.geojson`)

Inclui visualizador HTML interativo em MapLibre GL JS com filtros, inspeção de decisão
e fluxo de revisão manual exportável em JSON para o módulo de publicação.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any, Dict, List, Sequence

from .models import CalibrationDecision, EstablishmentRecord, GeoStatus


def build_audit_geojson_layers(
    establishments: Sequence[EstablishmentRecord],
    decisions: Sequence[CalibrationDecision],
    max_features: int = 2500,
) -> Dict[str, Dict[str, Any]]:
    """Constrói as 5 camadas GeoJSON separadas (+ vetores de deslocamento) para auditoria visual."""
    est_by_id = {e.id_interno: e for e in establishments}

    # Prioriza todos os casos calibrados e de revisão manual na visualização
    interesting = [
        d for d in decisions
        if d.geo_status in {GeoStatus.CONFIRMED_ENTRY, GeoStatus.ESTIMATED_ENTRY, GeoStatus.MANUAL_REVIEW}
        or d.candidate_count > 0
        or d.rejected_candidate_count > 0
    ]
    # Ordena: CONFIRMED -> ESTIMATED -> MANUAL_REVIEW -> outros com rejeição
    order_map = {
        GeoStatus.CONFIRMED_ENTRY: 0,
        GeoStatus.ESTIMATED_ENTRY: 1,
        GeoStatus.MANUAL_REVIEW: 2,
        GeoStatus.ADDRESS_LOCATION: 3,
        GeoStatus.ORIGINAL_LOCATION: 4,
    }
    interesting.sort(key=lambda d: (order_map.get(d.geo_status, 9), -d.geo_confidence, -d.distance_from_original_meters))
    selected = interesting[:max_features]

    orig_features: List[Dict[str, Any]] = []
    building_features: List[Dict[str, Any]] = []
    candidate_features: List[Dict[str, Any]] = []
    selected_features: List[Dict[str, Any]] = []
    road_features: List[Dict[str, Any]] = []
    line_features: List[Dict[str, Any]] = []

    seen_buildings = set()
    seen_roads = set()

    for dec in selected:
        est = est_by_id.get(dec.id_interno)
        endereco = est.endereco if est else ""
        precisao_orig = est.precisao_geografica if est else ""

        # Camada 1: Estabelecimento original
        orig_features.append(
            {
                "type": "Feature",
                "geometry": {
                    "type": "Point",
                    "coordinates": [round(dec.longitude_original, 7), round(dec.latitude_original, 7)],
                },
                "properties": {
                    "layer": "original_establishment",
                    "id": dec.establishment_id,
                    "id_interno": dec.id_interno,
                    "nome": dec.nome,
                    "uf": dec.uf,
                    "municipio": dec.municipio,
                    "endereco": endereco,
                    "precisao_original": precisao_orig,
                    "geo_status": dec.geo_status.value,
                    "geo_confidence": dec.geo_confidence,
                    "geo_source": dec.geo_source,
                    "calibration_method": dec.calibration_method,
                    "entry_type": dec.entry_type.value,
                    "entry_verified": dec.entry_verified,
                    "distance_from_original_meters": dec.distance_from_original_meters,
                    "road_connected": dec.road_connected,
                    "road_connection_type": dec.road_connection_type,
                    "nearest_road_name": dec.nearest_road_name,
                    "decision_reason": dec.decision_reason,
                    "latitude_calibrated": dec.latitude_calibrated,
                    "longitude_calibrated": dec.longitude_calibrated,
                },
            }
        )

        # Camada 2: Edifício associado
        if dec.building_ring_lonlat and len(dec.building_ring_lonlat) >= 4:
            bkey = (dec.associated_building_osm_type, dec.associated_building_osm_id, dec.id_interno)
            if bkey not in seen_buildings:
                seen_buildings.add(bkey)
                building_features.append(
                    {
                        "type": "Feature",
                        "geometry": {
                            "type": "Polygon",
                            "coordinates": [[[round(x, 7), round(y, 7)] for x, y in dec.building_ring_lonlat]],
                        },
                        "properties": {
                            "layer": "associated_building",
                            "id_interno": dec.id_interno,
                            "nome": dec.nome,
                            "uf": dec.uf,
                            "building_osm_id": dec.associated_building_osm_id,
                            "building_osm_type": dec.associated_building_osm_type,
                            "geo_status": dec.geo_status.value,
                        },
                    }
                )

        # Camada 3: Todas as entradas candidatas avaliadas (incluindo rejeitadas)
        for cand in dec.candidates:
            candidate_features.append(
                {
                    "type": "Feature",
                    "geometry": {
                        "type": "Point",
                        "coordinates": [round(cand.lon, 7), round(cand.lat, 7)],
                    },
                    "properties": {
                        "layer": "candidate_entrance",
                        "id_interno": dec.id_interno,
                        "nome": dec.nome,
                        "uf": dec.uf,
                        "entrance_osm_id": cand.entrance_osm_id,
                        "entry_type": cand.entry_type.value,
                        "evidence_tier": cand.evidence_tier,
                        "score": round(cand.score, 4),
                        "distance_from_original_m": round(cand.distance_from_original_m, 2),
                        "rejected": cand.rejected,
                        "rejection_reason": cand.rejection_reason,
                        "selected": (not cand.rejected and cand.entrance_osm_id == dec.selected_entrance_osm_id),
                        "geo_status": dec.geo_status.value,
                    },
                }
            )

        # Camada 4: Entrada selecionada + linha de deslocamento
        if dec.latitude_calibrated is not None and dec.longitude_calibrated is not None:
            selected_features.append(
                {
                    "type": "Feature",
                    "geometry": {
                        "type": "Point",
                        "coordinates": [round(dec.longitude_calibrated, 7), round(dec.latitude_calibrated, 7)],
                    },
                    "properties": {
                        "layer": "selected_entrance",
                        "id": dec.establishment_id,
                        "id_interno": dec.id_interno,
                        "nome": dec.nome,
                        "uf": dec.uf,
                        "municipio": dec.municipio,
                        "endereco": endereco,
                        "geo_status": dec.geo_status.value,
                        "geo_confidence": dec.geo_confidence,
                        "geo_source": dec.geo_source,
                        "calibration_method": dec.calibration_method,
                        "entry_type": dec.entry_type.value,
                        "entry_verified": dec.entry_verified,
                        "distance_from_original_meters": dec.distance_from_original_meters,
                        "selected_entrance_osm_id": dec.selected_entrance_osm_id,
                        "road_connected": dec.road_connected,
                        "road_connection_type": dec.road_connection_type,
                        "nearest_road_name": dec.nearest_road_name,
                        "decision_reason": dec.decision_reason,
                    },
                }
            )
            line_features.append(
                {
                    "type": "Feature",
                    "geometry": {
                        "type": "LineString",
                        "coordinates": [
                            [round(dec.longitude_original, 7), round(dec.latitude_original, 7)],
                            [round(dec.longitude_calibrated, 7), round(dec.latitude_calibrated, 7)],
                        ],
                    },
                    "properties": {
                        "layer": "displacement_line",
                        "id_interno": dec.id_interno,
                        "nome": dec.nome,
                        "uf": dec.uf,
                        "geo_status": dec.geo_status.value,
                        "distance_from_original_meters": dec.distance_from_original_meters,
                    },
                }
            )

        # Camada 5: Rede viária conectada
        if dec.connected_road_coords_lonlat and len(dec.connected_road_coords_lonlat) >= 2:
            rkey = (dec.nearest_road_name, round(dec.connected_road_coords_lonlat[0][0], 5), round(dec.connected_road_coords_lonlat[0][1], 5))
            if rkey not in seen_roads:
                seen_roads.add(rkey)
                road_features.append(
                    {
                        "type": "Feature",
                        "geometry": {
                            "type": "LineString",
                            "coordinates": [[round(x, 7), round(y, 7)] for x, y in dec.connected_road_coords_lonlat],
                        },
                        "properties": {
                            "layer": "road_network",
                            "id_interno": dec.id_interno,
                            "road_name": dec.nearest_road_name,
                            "connection_type": dec.road_connection_type,
                            "uf": dec.uf,
                        },
                    }
                )

    return {
        "original_establishments": {"type": "FeatureCollection", "features": orig_features},
        "associated_buildings": {"type": "FeatureCollection", "features": building_features},
        "candidate_entrances": {"type": "FeatureCollection", "features": candidate_features},
        "selected_entrances": {"type": "FeatureCollection", "features": selected_features},
        "displacement_lines": {"type": "FeatureCollection", "features": line_features},
        "road_network": {"type": "FeatureCollection", "features": road_features},
    }


def export_audit_visual_assets(
    output_dir: Path,
    establishments: Sequence[EstablishmentRecord],
    decisions: Sequence[CalibrationDecision],
    summary: Dict[str, Any],
    max_features: int = 2500,
) -> Dict[str, Path]:
    """Grava camadas GeoJSON separadas e visualizador cartográfico HTML interativo."""
    layers_dir = output_dir / "audit_layers"
    layers_dir.mkdir(parents=True, exist_ok=True)

    layers = build_audit_geojson_layers(establishments, decisions, max_features=max_features)
    written: Dict[str, Path] = {}
    for name, fc in layers.items():
        path = layers_dir / f"{name}.geojson"
        path.write_text(json.dumps(fc, ensure_ascii=False), encoding="utf-8")
        written[name] = path

    viewer_path = output_dir / "audit_viewer.html"
    viewer_path.write_text(_render_audit_viewer_html(layers, summary), encoding="utf-8")
    written["audit_viewer_html"] = viewer_path
    return written


def _render_audit_viewer_html(layers: Dict[str, Dict[str, Any]], summary: Dict[str, Any]) -> str:
    payload = json.dumps({"layers": layers, "summary": summary}, ensure_ascii=False).replace("</", "<\\/")
    return f"""<!DOCTYPE html>
<html lang="pt-BR">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>BuscaVet — Auditoria Cartográfica de Calibração por Entrada Física</title>
  <link href="https://unpkg.com/maplibre-gl@5.3.0/dist/maplibre-gl.css" rel="stylesheet" integrity="sha384-Nq6PQ+9vJPvw7U/VfDELyrWoGQMsy0gi6QShhaSrGzkpF5KkM40csg2leky+YMTd" crossorigin="anonymous" />
  <script src="https://unpkg.com/maplibre-gl@5.3.0/dist/maplibre-gl.js" integrity="sha384-lwoweBvLd/SJV/pFn4C9Dj9MR+0hltVUArfmLy5PPNG2vOnTCmy+w+gxbO/wzFgH" crossorigin="anonymous"></script>
  <style>
    :root {{
      --bg: #f7f8f4;
      --surface: #ffffff;
      --text: #172e2a;
      --muted: #526965;
      --green: #1d7b62;
      --green-dark: #155c49;
      --border: #d9e3df;
      --amber: #c27803;
      --red: #b42318;
      --blue: #1d4ed8;
    }}
    * {{ box-sizing: border-box; }}
    body {{
      margin: 0; font-family: 'Segoe UI', system-ui, -apple-system, sans-serif;
      background: var(--bg); color: var(--text); display: grid;
      grid-template-columns: 380px 1fr; height: 100vh; overflow: hidden;
    }}
    aside {{
      background: var(--surface); border-right: 1px solid var(--border);
      display: flex; flex-direction: column; overflow: hidden;
    }}
    header {{
      padding: 16px 18px; border-bottom: 1px solid var(--border);
      background: var(--green); color: #fff;
    }}
    header h1 {{ margin: 0; font-size: 16px; font-weight: 700; }}
    header p {{ margin: 4px 0 0; font-size: 12px; opacity: 0.9; }}
    .section {{ padding: 12px 16px; border-bottom: 1px solid var(--border); }}
    .section h2 {{ margin: 0 0 8px; font-size: 12px; text-transform: uppercase; letter-spacing: .04em; color: var(--muted); }}
    .stats-grid {{ display: grid; grid-template-columns: repeat(2, 1fr); gap: 8px; }}
    .stat-card {{
      background: var(--bg); border: 1px solid var(--border); border-radius: 8px; padding: 8px 10px;
    }}
    .stat-card strong {{ display: block; font-size: 17px; color: var(--green-dark); }}
    .stat-card span {{ font-size: 11px; color: var(--muted); }}
    .filters {{ display: grid; grid-template-columns: 1fr 1fr; gap: 8px; }}
    select, button {{
      font-family: inherit; font-size: 13px; border-radius: 6px; padding: 7px 9px;
      border: 1px solid var(--border); background: #fff; color: var(--text);
    }}
    button.primary {{ background: var(--green); color: #fff; border-color: var(--green); cursor: pointer; font-weight: 600; }}
    button.primary:hover {{ background: var(--green-dark); }}
    button.secondary {{ background: var(--bg); cursor: pointer; }}
    .layer-toggles {{ display: grid; grid-template-columns: 1fr 1fr; gap: 6px; font-size: 12px; }}
    .layer-toggles label {{ display: flex; align-items: center; gap: 6px; cursor: pointer; }}
    .swatch {{ width: 10px; height: 10px; border-radius: 50%; display: inline-block; }}
    .case-list {{ flex: 1; overflow-y: auto; padding: 8px 12px; }}
    .case-item {{
      border: 1px solid var(--border); border-radius: 8px; padding: 10px; margin-bottom: 8px;
      cursor: pointer; background: #fff; transition: border-color .15s;
    }}
    .case-item:hover, .case-item.active {{ border-color: var(--green); background: #f2faf7; }}
    .case-title {{ font-weight: 600; font-size: 13px; margin-bottom: 4px; }}
    .case-meta {{ font-size: 11px; color: var(--muted); display: flex; gap: 8px; flex-wrap: wrap; }}
    .badge {{
      display: inline-block; padding: 2px 6px; border-radius: 999px; font-size: 10px; font-weight: 700;
    }}
    .badge.CONFIRMED_ENTRY {{ background: #dcfce7; color: #166534; }}
    .badge.ESTIMATED_ENTRY {{ background: #dbeafe; color: #1e40af; }}
    .badge.MANUAL_REVIEW {{ background: #fef3c7; color: #92400e; }}
    .badge.ADDRESS_LOCATION, .badge.ORIGINAL_LOCATION {{ background: #f3f4f6; color: #374151; }}
    .review-bar {{ display: flex; gap: 6px; margin-top: 8px; flex-wrap: wrap; }}
    .review-bar button {{ font-size: 11px; padding: 4px 8px; }}
    #map {{ width: 100%; height: 100%; }}
    .inspector {{
      position: fixed; right: 16px; bottom: 16px; width: 360px; max-height: 46vh; overflow-y: auto;
      background: rgba(255,255,255,0.97); border: 1px solid var(--border); border-radius: 12px;
      padding: 14px; box-shadow: 0 10px 30px rgba(0,0,0,0.12); display: none; z-index: 10; font-size: 12px;
    }}
    .inspector h3 {{ margin: 0 0 8px; font-size: 14px; }}
    .inspector dl {{ margin: 0; display: grid; grid-template-columns: 130px 1fr; gap: 4px 8px; }}
    .inspector dt {{ color: var(--muted); font-weight: 600; }}
    .inspector dd {{ margin: 0; word-break: break-word; }}
  </style>
</head>
<body>
  <aside>
    <header>
      <h1>BuscaVet — Auditoria Geográfica</h1>
      <p>Calibração por Entrada Física (Modo Simulação)</p>
    </header>

    <div class="section">
      <h2>Resumo Nacional</h2>
      <div class="stats-grid" id="statsGrid"></div>
    </div>

    <div class="section">
      <h2>Camadas Cartográficas</h2>
      <div class="layer-toggles">
        <label><input type="checkbox" data-layer="orig" checked /><span class="swatch" style="background:#b42318"></span> Original</label>
        <label><input type="checkbox" data-layer="building" checked /><span class="swatch" style="background:#1d4ed8"></span> Edifício</label>
        <label><input type="checkbox" data-layer="cand" checked /><span class="swatch" style="background:#c27803"></span> Candidatas</label>
        <label><input type="checkbox" data-layer="selected" checked /><span class="swatch" style="background:#1d7b62"></span> Selecionada</label>
        <label><input type="checkbox" data-layer="road" checked /><span class="swatch" style="background:#6d28d9"></span> Rede Viária</label>
        <label><input type="checkbox" data-layer="line" checked /><span class="swatch" style="background:#111827"></span> Deslocamento</label>
      </div>
    </div>

    <div class="section">
      <h2>Filtros & Revisão Manual</h2>
      <div class="filters">
        <select id="statusFilter">
          <option value="ALL">Todos os status</option>
          <option value="CONFIRMED_ENTRY">CONFIRMED_ENTRY</option>
          <option value="ESTIMATED_ENTRY">ESTIMATED_ENTRY</option>
          <option value="MANUAL_REVIEW">MANUAL_REVIEW</option>
          <option value="ORIGINAL_LOCATION">Rejeitados / Original</option>
        </select>
        <select id="ufFilter">
          <option value="ALL">Todas as UFs</option>
        </select>
      </div>
      <div style="margin-top:8px; display:flex; gap:8px; align-items:center;">
        <button class="primary" id="exportReviewsBtn" style="flex:1">Exportar Revisões (<span id="reviewCount">0</span>)</button>
      </div>
    </div>

    <div class="case-list" id="caseList"></div>
  </aside>

  <div id="map"></div>
  <div class="inspector" id="inspector"></div>

  <script>
    const AUDIT_DATA = {payload};
    const layers = AUDIT_DATA.layers;
    const nat = AUDIT_DATA.summary.national;
    const reviewDecisions = {{}};

    function escapeHtml(value) {{
      return String(value ?? '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;')
        .replace(/'/g, '&#39;');
    }}

    function safeStatusClass(status) {{
      const allowed = ['CONFIRMED_ENTRY', 'ESTIMATED_ENTRY', 'MANUAL_REVIEW', 'ADDRESS_LOCATION', 'ORIGINAL_LOCATION'];
      return allowed.includes(status) ? status : 'ORIGINAL_LOCATION';
    }}

    const statsGrid = document.getElementById('statsGrid');
    [
      ['Confirmadas', nat.confirmed_entry],
      ['Estimadas', nat.estimated_entry],
      ['Revisão Manual', nat.manual_review],
      ['Endereço CNEFE', nat.address_location],
    ].forEach(([label, val]) => {{
      const el = document.createElement('div');
      el.className = 'stat-card';
      const strong = document.createElement('strong');
      strong.textContent = Number(val).toLocaleString('pt-BR');
      const span = document.createElement('span');
      span.textContent = label;
      el.append(strong, span);
      statsGrid.appendChild(el);
    }});

    const ufSet = new Set(layers.original_establishments.features.map(f => f.properties.uf).filter(Boolean));
    const ufSelect = document.getElementById('ufFilter');
    [...ufSet].sort().forEach(uf => {{
      const opt = document.createElement('option');
      opt.value = uf; opt.textContent = uf;
      ufSelect.appendChild(opt);
    }});

    const map = new maplibregl.Map({{
      container: 'map',
      style: 'https://tiles.openfreemap.org/styles/positron',
      center: [-47.8825, -15.7942],
      zoom: 4
    }});
    map.addControl(new maplibregl.NavigationControl(), 'top-right');

    const layerGroupMap = {{
      orig: ['orig-points'],
      building: ['building-fill', 'building-line'],
      cand: ['cand-points'],
      selected: ['selected-points'],
      road: ['road-lines'],
      line: ['disp-lines'],
    }};

    map.on('load', () => {{
      map.addSource('orig', {{ type: 'geojson', data: layers.original_establishments }});
      map.addSource('building', {{ type: 'geojson', data: layers.associated_buildings }});
      map.addSource('cand', {{ type: 'geojson', data: layers.candidate_entrances }});
      map.addSource('selected', {{ type: 'geojson', data: layers.selected_entrances }});
      map.addSource('line', {{ type: 'geojson', data: layers.displacement_lines }});
      map.addSource('road', {{ type: 'geojson', data: layers.road_network }});

      map.addLayer({{ id: 'road-lines', type: 'line', source: 'road', paint: {{ 'line-color': '#6d28d9', 'line-width': 3, 'line-opacity': 0.7 }} }});
      map.addLayer({{ id: 'building-fill', type: 'fill', source: 'building', paint: {{ 'fill-color': '#1d4ed8', 'fill-opacity': 0.18 }} }});
      map.addLayer({{ id: 'building-line', type: 'line', source: 'building', paint: {{ 'line-color': '#1d4ed8', 'line-width': 2 }} }});
      map.addLayer({{ id: 'disp-lines', type: 'line', source: 'line', paint: {{ 'line-color': '#111827', 'line-width': 2, 'line-dasharray': [2, 2] }} }});
      map.addLayer({{ id: 'orig-points', type: 'circle', source: 'orig', paint: {{ 'circle-radius': 6, 'circle-color': '#b42318', 'circle-stroke-color': '#fff', 'circle-stroke-width': 1.5 }} }});
      map.addLayer({{ id: 'cand-points', type: 'circle', source: 'cand', paint: {{ 'circle-radius': 5, 'circle-color': ['case', ['get', 'rejected'], '#9ca3af', '#c27803'], 'circle-stroke-color': '#fff', 'circle-stroke-width': 1 }} }});
      map.addLayer({{ id: 'selected-points', type: 'circle', source: 'selected', paint: {{ 'circle-radius': 7, 'circle-color': '#1d7b62', 'circle-stroke-color': '#fff', 'circle-stroke-width': 2 }} }});

      if (layers.original_establishments.features.length > 0) {{
        const first = layers.original_establishments.features[0].geometry.coordinates;
        map.jumpTo({{ center: first, zoom: 17 }});
      }}
    }});

    document.querySelectorAll('.layer-toggles input').forEach(cb => {{
      cb.addEventListener('change', () => {{
        const ids = layerGroupMap[cb.dataset.layer] || [];
        ids.forEach(id => {{
          if (map.getLayer(id)) map.setLayoutProperty(id, 'visibility', cb.checked ? 'visible' : 'none');
        }});
      }});
    }});

    function showInspector(f) {{
      const p = f.properties;
      const box = document.getElementById('inspector');
      box.style.display = 'block';
      box.replaceChildren();

      const heading = document.createElement('h3');
      heading.textContent = p.nome || p.id_interno || '';
      const dl = document.createElement('dl');

      const addRow = (label, value, isBadge = false) => {{
        const dt = document.createElement('dt');
        dt.textContent = label;
        const dd = document.createElement('dd');
        if (isBadge) {{
          const badge = document.createElement('span');
          badge.className = `badge ${{safeStatusClass(value)}}`;
          badge.textContent = String(value ?? '');
          dd.appendChild(badge);
        }} else {{
          dd.textContent = String(value ?? '—');
        }}
        dl.append(dt, dd);
      }};

      addRow('ID Interno', p.id_interno);
      addRow('Status', p.geo_status, true);
      addRow('Confiança', p.geo_confidence);
      addRow('Tipo Entrada', p.entry_type);
      addRow('Fonte', p.geo_source);
      addRow('Método', p.calibration_method);
      addRow('Deslocamento', `${{p.distance_from_original_meters}} m`);
      addRow('Via Conectada', p.road_connected ? (p.nearest_road_name || p.road_connection_type) : 'Não verificada');
      addRow('Endereço', p.endereco || '—');
      addRow('Motivo', p.decision_reason || '—');
      box.append(heading, dl);
    }}

    function recordReview(idInterno, action) {{
      reviewDecisions[idInterno] = {{ id_interno: idInterno, action, reviewed_at: new Date().toISOString() }};
      document.getElementById('reviewCount').textContent = Object.keys(reviewDecisions).length;
      renderCaseList();
    }}

    function renderCaseList() {{
      const st = document.getElementById('statusFilter').value;
      const uf = document.getElementById('ufFilter').value;
      const listEl = document.getElementById('caseList');
      listEl.replaceChildren();

      const filtered = layers.original_establishments.features.filter(f => {{
        const p = f.properties;
        if (st !== 'ALL' && p.geo_status !== st) return false;
        if (uf !== 'ALL' && p.uf !== uf) return false;
        return true;
      }}).slice(0, 300);

      filtered.forEach(f => {{
        const p = f.properties;
        const rev = reviewDecisions[p.id_interno];
        const card = document.createElement('div');
        card.className = 'case-item';

        const title = document.createElement('div');
        title.className = 'case-title';
        title.textContent = p.nome || p.id_interno || '';

        const meta = document.createElement('div');
        meta.className = 'case-meta';

        const badge = document.createElement('span');
        badge.className = `badge ${{safeStatusClass(p.geo_status)}}`;
        badge.textContent = String(p.geo_status ?? '');

        const place = document.createElement('span');
        place.textContent = `${{p.municipio || ''}} / ${{p.uf || ''}}`;

        const dist = document.createElement('span');
        dist.textContent = `${{p.distance_from_original_meters}} m`;

        meta.append(badge, place, dist);
        if (rev) {{
          const revEl = document.createElement('strong');
          revEl.textContent = `Revisão: ${{rev.action}}`;
          meta.appendChild(revEl);
        }}

        const reviewBar = document.createElement('div');
        reviewBar.className = 'review-bar';

        const approveBtn = document.createElement('button');
        approveBtn.className = 'secondary';
        approveBtn.dataset.act = 'APPROVE_CANDIDATE';
        approveBtn.textContent = 'Aprovar entrada';

        const keepBtn = document.createElement('button');
        keepBtn.className = 'secondary';
        keepBtn.dataset.act = 'KEEP_ORIGINAL';
        keepBtn.textContent = 'Manter original';

        reviewBar.append(approveBtn, keepBtn);
        card.append(title, meta, reviewBar);

        card.addEventListener('click', (e) => {{
          if (e.target.dataset && e.target.dataset.act) {{
            e.stopPropagation();
            recordReview(p.id_interno, e.target.dataset.act);
            return;
          }}
          map.flyTo({{ center: f.geometry.coordinates, zoom: 18, duration: 500 }});
          showInspector(f);
        }});
        listEl.appendChild(card);
      }});
    }}

    document.getElementById('statusFilter').addEventListener('change', renderCaseList);
    document.getElementById('ufFilter').addEventListener('change', renderCaseList);
    document.getElementById('exportReviewsBtn').addEventListener('click', () => {{
      const blob = new Blob([JSON.stringify({{ decisions: Object.values(reviewDecisions) }}, null, 2)], {{ type: 'application/json' }});
      const a = document.createElement('a');
      a.href = URL.createObjectURL(blob);
      a.download = 'manual_review_decisions.json';
      a.click();
    }});
    renderCaseList();
  </script>
</body>
</html>
"""
