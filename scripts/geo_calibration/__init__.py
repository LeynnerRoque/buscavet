"""
BuscaVet — Módulo de Calibração Geográfica por Entrada Física.

Componentes:
- models: Enums, modelos de evidência, candidatos, resultado de calibração e configurações.
- normalization: Normalização de nomes, logradouros, números prediais, CEPs e geometria Haversine.
- osm_evidence_extractor: Extração de entradas, edifícios, relações e rede viária do OSM Brasil (PyOsmium + DuckDB).
- spatial_matcher: Associação espacial e cadastral conservadora estabelecimento <-> edifício <-> entrada <-> via.
- calibration_engine: Orquestração da calibração (modo simulação por padrão) e geração de relatórios.
- publication: Controle de publicação (latitude_active/longitude_active), revisão manual, histórico e rollback.
- audit_exporter: Exportação de base de auditoria, camadas GeoJSON e visualizador cartográfico HTML interativo.
"""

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
)

__all__ = [
    "CalibrationConfig",
    "CalibrationDecision",
    "CandidateEntrance",
    "EntryType",
    "EstablishmentRecord",
    "GeoPrecisionLevel",
    "GeoStatus",
    "OsmBuilding",
    "OsmEntrance",
    "OsmRoadWay",
]
