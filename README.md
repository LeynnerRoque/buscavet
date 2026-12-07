# BuscaVet

Aplicação de busca e cadastro de veterinários, construída com Quarkus, Java 21, Hibernate ORM/Panache, H2 e Leaflet. Especialidades e profissionais de demonstração são carregados na inicialização; o banco em memória é recriado quando a aplicação reinicia.

## Executar localmente

Com Java 21 instalado, inicie o modo de desenvolvimento:

```sh
./mvnw quarkus:dev
```

Abra <http://localhost:8080> para ver o mapa. A geolocalização do navegador precisa de permissão e de um contexto seguro (localhost é permitido); se não estiver disponível, o mapa usa Campinas como região padrão.

## API

- `GET /api/veterinarians` lista todos os veterinários.
- `GET /api/veterinarians?lat=-22.9056&lng=-47.0608&radiusKm=10` filtra e ordena pela distância.
- `GET /api/veterinarians/1` retorna a ficha completa de um veterinário.
- `POST /api/veterinarians` cadastra um veterinário com `nome`, `crmv`, `email`, `telefone` (opcional), `cidade`, `latitude`, `longitude` e uma lista `especialidades` contendo IDs.
- `PUT /api/veterinarians/{id}` atualiza os mesmos campos de um veterinário existente.
- `DELETE /api/veterinarians/{id}` remove o veterinário.
- `GET /api/specialties` lista as especialidades disponíveis para cadastro.
- `GET /api/geocoding/search?q=Campinas` procura um endereço no Brasil e retorna `latitude`, `longitude` e `displayName`.

A especificação OpenAPI fica em <http://localhost:8080/q/openapi> e o Swagger UI em <http://localhost:8080/q/swagger-ui>.

No mapa, use a busca para procurar cidade, bairro ou CEP. Essa busca chama a API Java do BuscaVet, que consulta o Nominatim/OpenStreetMap no backend. O botão de cadastro abre um menu lateral; informe os dados e marque as especialidades. A localização pode ser definida pelo centro do mapa ou escolhendo e arrastando um ponto no mapa.

Exemplo de validação: `curl http://localhost:8080/api/veterinarians` e `curl http://localhost:8080/api/specialties`.

## Testes e pacote

```sh
./mvnw test
./mvnw package
```

O armazenamento é isolado pelas portas `VetRepository`, `SpecialtyRepository` e `VeterinaryEstablishmentRepository`; para substituir o armazenamento atual futuramente, basta trocar o adaptador configurado. O cadastro está disponível nesta etapa; autenticação e restrição administrativa ainda não fazem parte do escopo.

## Base Nacional de Estabelecimentos Veterinários (CSV / Excel)

O BuscaVet carrega a base nacional unificada de estabelecimentos veterinários reais em todo o Brasil, combinando:

1. **OpenStreetMap Brasil** (`brazil-latest.osm.pbf`, Geofabrik — processado via PyOsmium em `scripts/extract_brazil_veterinary.py`), preservando `osm_id`, `osm_type`, horários, atendimento 24h, website, WhatsApp e especialidades;
2. **Dados Abertos de CNPJ da Receita Federal do Brasil** (CNAE Principal `7500-1/00 — Atividades Veterinárias`, Situação Cadastral `02 — ATIVA`, processado em streaming por `scripts/extract_rfb_cnpj_veterinary.py`) com geocodificação local oficial via **`geocodebr` (IPEA / IBGE CNEFE 2022)**;
3. **Fusão e deduplicação inteligente** em `scripts/build_national_dataset.py` (enriquece registros OSM com CNPJ/endereço/telefone/e-mail oficiais sem criar duplicidades e adiciona todos os estabelecimentos ativos mapeados pela RFB em todas as 26 UFs + DF).

Arquivos gerados em `data/national/`:

- `data/national/buscavet_estabelecimentos.csv` — fonte primária consumida pelo backend Quarkus em memória (com índice espacial em grade);
- `data/national/buscavet_estabelecimentos.xlsx` — planilha de auditoria e manutenção manual com 6 abas (`Estabelecimentos`, `Contatos`, `Funcionamento`, `Serviços`, `Cobertura`, `Auditoria`);
- `data/national/buscavet_raw_tags.csv` — preservação integral das tags originais do OpenStreetMap;
- `data/national/buscavet_cobertura_nacional.csv` — cobertura estatística das 26 UFs + DF e 5 regiões;
- `data/national/importacao_log.csv` — histórico auditável de importações.

### Endpoints de Estabelecimentos

- `GET /api/establishments/nearby?lat=...&lng=...&radiusKm=2` — busca por proximidade com filtros combináveis (`hours`, `types`, `wildAnimals`, `exoticAnimals`, `emergency`, `surgery`, `hospitalization`);
- `GET /api/establishments/bounds?south=...&west=...&north=...&east=...` — busca dinâmica pela área visível do mapa (viewport);
- `GET /api/establishments/{id}` — ficha completa de um estabelecimento;
- `GET /api/establishments/status` — resumo da base carregada em memória;
- `POST /api/establishments/reload` — recarregamento controlado do CSV sem reiniciar o servidor.

### Como atualizar a base nacional

1. Atualizar o extrato OpenStreetMap Brasil (Geofabrik) e reextrair:
   ```sh
   curl -fSL -C - https://download.geofabrik.de/south-america/brazil-latest.osm.pbf -o data/raw/brazil-latest.osm.pbf
   py scripts/extract_brazil_veterinary.py
   copy data\national\buscavet_estabelecimentos.csv data\raw\osm_veterinary_base.csv
   ```
2. Baixar, filtrar (`CNAE 7500-1/00` ativos) e geocodificar localmente a base oficial da Receita Federal (`pip install osmium openpyxl requests geocodebr`):
   ```sh
   py scripts/extract_rfb_cnpj_veterinary.py --workers 3
   ```
3. Consolidar OSM + Receita Federal nos 5 arquivos finais de `data/national/`:
   ```sh
   py scripts/build_national_dataset.py
   ```
4. Recarregar a base em memória no Quarkus (sem reiniciar):
   ```sh
   curl -X POST http://localhost:8081/api/establishments/reload
   ```

### Migração futura para PostgreSQL + PostGIS

O domínio e a camada de serviços não dependem do formato CSV nem de planilhas Excel. Quando desejar migrar para PostgreSQL + PostGIS:

1. Importe `data/national/buscavet_estabelecimentos.csv` usando `scripts/migrate_csv_to_postgres.sql` (via `psql`) ou `scripts/migrate_csv_to_postgres.py` (`pip install psycopg[binary]`);
2. Configure `buscavet.establishments.storage=jpa` e as credenciais PostgreSQL em `application.properties`.

### Licenças e Atribuição

- **OpenStreetMap:** `© contribuidores do OpenStreetMap`, sob a licença **Open Database License (ODbL 1.0)** — <https://www.openstreetmap.org/copyright>.
- **Receita Federal do Brasil:** Dados Abertos do CNPJ (uso público oficial — Decreto nº 8.777/2016).
- **IBGE / IPEA (`geocodebr`):** Cadastro Nacional de Endereços para Fins Estatísticos (CNEFE 2022 — dados públicos oficiais).
- Valores ausentes permanecem vazios/nulos e nunca são inventados; a precisão geográfica de cada registro é informada explicitamente na coluna `precisao_geografica`.

## Módulo de Calibração Geográfica por Entrada Física

O BuscaVet inclui um módulo conservador de calibração geográfica (`scripts/geo_calibration/`) que analisa evidências do OpenStreetMap Brasil (`entrance=*`, `barrier=*`, `building=*`, `highway=*` e relações) junto aos registros oficiais RFB/CNEFE para identificar a entrada física de acesso aos estabelecimentos sem sobrescrever as coordenadas originais.

1. Executar simulação nacional (gera candidatos, base de auditoria, relatórios em `data/calibration/reports/` e visualizador cartográfico `data/calibration/audit_viewer.html`, sem alterar `data/national/buscavet_estabelecimentos.csv`):
   ```sh
   py -3.13 scripts/calibrate_entrances.py
   ```
2. Validar e publicar de forma controlada (com snapshot pré-publicação, histórico em JSONL e verificação SHA-256):
   ```sh
   py -3.13 scripts/publish_calibration.py publish --dry-run
   py -3.13 scripts/publish_calibration.py publish
   ```
3. Aplicar revisões manuais exportadas da auditoria visual ou executar rollback integral:
   ```sh
   py -3.13 scripts/publish_calibration.py apply-review --decisions manual_review_decisions.json
   py -3.13 scripts/publish_calibration.py rollback
   ```
4. Executar testes automatizados do módulo:
   ```sh
   py -3.13 -m pytest tests/test_geo_calibration.py -v
   ```
