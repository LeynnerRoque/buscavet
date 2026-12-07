# BuscaVet — Relatório de Auditoria Inicial de Calibração Geográfica por Entrada Física

- **Data de geração (UTC):** `2026-12-07T16:55:47Z`
- **Modo de execução:** `SIMULAÇÃO (base ativa preservada intacta)`
- **Total de estabelecimentos avaliados:** **48.276**
- **UFs avaliadas:** `28` | **Municípios:** `3.463`

> **Nota metodológica:** Os indicadores abaixo representam estritamente o volume de evidências cartográficas e cadastrais identificadas na base (OSM + RFB + IBGE CNEFE 2022). **Nenhuma taxa de precisão geográfica de campo é declarada** sem validação presencial ou referência independente.

## 1. Resumo Nacional por Classificação (`geo_status`)

| Classificação (`geo_status`) | Quantidade | Percentual | Significado |
| :--- | ---: | ---: | :--- |
| `CONFIRMED_ENTRY` | 189 | 0.39% | Entrada física identificada e associada com alta confiança |
| `ESTIMATED_ENTRY` | 51 | 0.11% | Entrada candidata estimada com evidências consistentes |
| `ADDRESS_LOCATION` | 27.306 | 56.56% | Endereço individual identificado (CNEFE/OSM), entrada não confirmada |
| `ORIGINAL_LOCATION` | 20.639 | 42.75% | Coordenada original mantida sem evidência superior |
| `MANUAL_REVIEW` | 91 | 0.19% | Ambiguidade, multi-inquilino ou deslocamento acima do limite seguro |

## 2. Evidências OSM Extraídas na Região de Interesse (ROI)

- **Entradas/Acessos extraídos (`entrance=*` / `barrier=*`):** 67418
- **Edifícios extraídos (`building=*` ways + relations):** 9184
- **Trechos de rede viária (`highway=*`):** 92432
- **Candidatos vizinhos/conflitantes rejeitados automaticamente:** 5746
- **Candidatos com conectividade viária verificada:** 110

## 3. Estatísticas de Deslocamento (Candidatos com Entrada Identificada)

- **Total com coordenada candidata:** 331
- **Distância média de deslocamento:** `34.71 m`
- **Distância mediana de deslocamento:** `17.97 m`
- **Distância máxima observada:** `186.31 m`
- **Deslocados `above_10m`:** 258
- **Deslocados `above_25m`:** 144
- **Deslocados `above_50m`:** 67
- **Deslocados `above_100m`:** 26

## 4. Distribuição por Fonte (`geo_source`)

| Fonte (`geo_source`) | Quantidade |
| :--- | ---: |
| `IBGE_CNEFE_2022` | 26.998 |
| `RFB_CNEFE_ORIGINAL` | 19.482 |
| `OSM_ORIGINAL` | 1.157 |
| `OSM_ADDRESS_NODE` | 308 |
| `OSM_ENTRANCE_NODE` | 207 |
| `OSM_BUILDING_ENTRANCE` | 102 |
| `OSM_PROPERTY_ACCESS` | 22 |

## 5. Distribuição por Tipo de Entrada (`entry_type`)

| Tipo de Entrada (`entry_type`) | Quantidade |
| :--- | ---: |
| `NONE` | 47.945 |
| `UNIDENTIFIED_ENTRANCE` | 221 |
| `MAIN_ENTRANCE` | 91 |
| `VEHICLE_ACCESS` | 16 |
| `PEDESTRIAN_ACCESS` | 2 |
| `SECONDARY_ENTRANCE` | 1 |

## 6. Resumo por Unidade Federativa (UF)

| UF | Total | Confirmadas | Estimadas | Endereço | Originais | Revisão Manual | Média (m) | Mediana (m) |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `AC` | 72 | 0 | 0 | 26 | 46 | 0 | 0.0 | 0.0 |
| `AL` | 300 | 1 | 1 | 142 | 155 | 1 | 15.16 | 9.12 |
| `AM` | 450 | 0 | 0 | 175 | 275 | 0 | 0.0 | 0.0 |
| `AP` | 38 | 0 | 0 | 18 | 20 | 0 | 0.0 | 0.0 |
| `BA` | 1444 | 0 | 0 | 583 | 835 | 26 | 136.76 | 141.94 |
| `CE` | 1045 | 0 | 1 | 510 | 533 | 1 | 39.7 | 39.7 |
| `DF` | 1136 | 0 | 1 | 10 | 1125 | 0 | 17.16 | 17.16 |
| `ES` | 824 | 13 | 0 | 438 | 372 | 1 | 15.03 | 15.02 |
| `GO` | 1398 | 0 | 0 | 269 | 1128 | 1 | 68.59 | 68.59 |
| `MA` | 378 | 1 | 0 | 140 | 237 | 0 | 15.43 | 15.43 |
| `MG` | 5108 | 5 | 2 | 3500 | 1601 | 0 | 22.69 | 10.03 |
| `MS` | 713 | 0 | 0 | 442 | 271 | 0 | 0.0 | 0.0 |
| `MT` | 777 | 0 | 0 | 268 | 509 | 0 | 0.0 | 0.0 |
| `N/I` | 7 | 0 | 0 | 1 | 6 | 0 | 0.0 | 0.0 |
| `PA` | 534 | 0 | 0 | 202 | 332 | 0 | 0.0 | 0.0 |
| `PB` | 485 | 2 | 1 | 235 | 247 | 0 | 6.78 | 7.03 |
| `PE` | 744 | 1 | 0 | 380 | 362 | 1 | 96.27 | 96.27 |
| `PI` | 246 | 0 | 0 | 96 | 150 | 0 | 0.0 | 0.0 |
| `PR` | 3964 | 0 | 1 | 2529 | 1429 | 5 | 17.18 | 17.49 |
| `RJ` | 3154 | 3 | 1 | 1868 | 1279 | 3 | 17.36 | 8.26 |
| `RN` | 449 | 0 | 0 | 227 | 222 | 0 | 0.0 | 0.0 |
| `RO` | 257 | 0 | 0 | 77 | 180 | 0 | 0.0 | 0.0 |
| `RR` | 70 | 0 | 0 | 50 | 20 | 0 | 0.0 | 0.0 |
| `RS` | 4000 | 2 | 5 | 2480 | 1472 | 41 | 19.92 | 17.01 |
| `SC` | 2492 | 2 | 1 | 1477 | 1008 | 4 | 18.95 | 15.12 |
| `SE` | 276 | 0 | 0 | 156 | 120 | 0 | 0.0 | 0.0 |
| `SP` | 17692 | 159 | 37 | 10968 | 6521 | 7 | 28.63 | 23.13 |
| `TO` | 223 | 0 | 0 | 39 | 184 | 0 | 0.0 | 0.0 |

## 7. Amostra de Casos Candidatos / Revisão Manual

| ID Interno | Nome | UF | Status | Tipo Entrada | Confiança | Deslocamento (m) | Método |
| :--- | :--- | :--- | :--- | :--- | ---: | ---: | :--- |
| `BV-W-411082339` | É o Bicho | `AL` | `CONFIRMED_ENTRY` | `MAIN_ENTRANCE` | 0.99 | 9.1 | `OSM_BUILDING_VERTEX_ENTRANCE` |
| `BV-W-430090091` | Pedigree - Clínica Veterinária | `AL` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.99 | 4.8 | `MULTI_TENANT_BUILDING_AMBIGUITY` |
| `BV-W-267323747` | HC Pet | `AL` | `ESTIMATED_ENTRY` | `VEHICLE_ACCESS` | 0.77 | 31.5 | `OSM_ACCESS_GATE_ROAD_LINK` |
| `BV-N-12081697935` | Bem Animal Vet | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.88 | 7.4 | `MULTI_TENANT_BUILDING_AMBIGUITY` |
| `BV-CNPJ-54761881000192` | Animal Zhen | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-58292372000119` | Aoa Veterinaria LTDA | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-52700063000154` | Diagno Scan LTDA | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-63506670000102` | Diego da Silva Santos Servicos Veterinarios L | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-68265236000193` | Fernanda Oliveira LTDA | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-51290432000115` | Fgvet Diagnostico por Imagem LTDA | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-68884043000110` | Fiolly VET | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-64072764000175` | Gsa Veterinaria Integrativa | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-64785380000108` | Hebert Sena Marques LTDA | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-65953660000132` | If Servicos Veterinarios | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |
| `BV-CNPJ-54940570000190` | Joyr Paiva VET | `BA` | `MANUAL_REVIEW` | `MAIN_ENTRANCE` | 0.89 | 141.9 | `DISPLACEMENT_EXCEEDS_THRESHOLD` |

## 8. Licenças e Atribuição

- OpenStreetMap © contribuidores do OpenStreetMap (ODbL 1.0); Dados Abertos CNPJ — Receita Federal do Brasil; IBGE CNEFE 2022.
