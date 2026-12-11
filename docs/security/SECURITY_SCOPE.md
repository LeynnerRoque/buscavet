# Escopo, Metodologia e Limitações da Auditoria de Segurança — BuscaVet

- **Projeto:** BuscaVet (`D:\Buscavet\buscavet-main\buscavet-main`)
- **Branch / Commit Auditado:** `main` @ `6bedb255316f2920197d0a52a958e818653a15bb` (intacto, sem modificações na aplicação)
- **Data:** 2026-12-10

---

## 1. Escopo Analisado

### Backend Java 21 / Quarkus 4 (`src/main/java/br/com/buscavet/`)
- **Recursos REST (`interfaces/rest/`):** `AuthResource.java`, `VetAccountResource.java`, `VetResource.java`, `VeterinaryEstablishmentResource.java`, `GeocodingResource.java`, `SpecialtyResource.java`, `HealthResource.java`, `ApiExceptionMapper.java`.
- **Serviços e DTOs (`application/`):** `AuthService.java`, `SessionTokenService.java`, `VetAccountManagementService.java`, `VetService.java`, `VeterinaryEstablishmentService.java`, `VeterinaryEstablishmentUpsertService.java`, `GeocodingService.java`, `AuthDtos.java`, `VetProfileDtos.java`, `VetCreateRequest.java`, `VeterinaryEstablishmentResponse.java`.
- **Domínio (`domain/`):** `GeoBounds.java`, `GeoLocation.java`, `VeterinaryEstablishment.java`, `VetAccount.java`, `VetProfile.java`, `ServiceRequestItem.java`.
- **Persistência e Integrações (`infrastructure/`):** `JpaVetRepositories.java`, `JpaVetRepository.java`, `JpaSpecialtyRepository.java`, `JpaVeterinaryEstablishmentRepository.java`, `VetAccountEntity.java`, `VetProfileEntity.java`, `ServiceRequestEntity.java`, `CsvVeterinaryEstablishmentRepository.java`, `CsvEstablishmentParser.java`, `NominatimGeocodingAdapter.java`, `OpenStreetMapVeterinaryAdapter.java`.

### Frontend (`src/main/resources/META-INF/resources/`)
- **HTML:** `index.html`, `vet-home.html`.
- **JavaScript:** `js/main.js`, `js/vet-home.js`, `js/ui/VeterinarianProfileView.js`, `js/ui/LeftMenuDrawerView.js`, `js/ui/VetDrawerMenuView.js`, `js/ui/EstablishmentFilterView.js`, `js/ui/SearchBarView.js`, `js/ui/FocusTrap.js`, `js/ui/settings/*.js`, `js/map/MapView.js`, `js/services/*.js`, `js/i18n/I18nService.js`, `js/config/MapConfig.js`.
- **CSS:** `css/styles.css`.

### Dados Nacionais, Calibração Geográfica e Scripts (`data/` e `scripts/`)
- `data/national/buscavet_estabelecimentos.csv` (48.276 registros inspecionados para prefixos de fórmula CSV).
- `scripts/migrate_csv_to_postgres.py`, `scripts/migrate_csv_to_postgres.sql`, `scripts/build_national_dataset.py`.
- `scripts/geo_calibration/` (`models.py`, `calibration_engine.py`, `publication.py`, `audit_exporter.py`, `spatial_matcher.py`, `osm_evidence_extractor.py`).

### Configuração, Build e Infraestrutura
- `src/main/resources/application.properties`, `pom.xml`, `Dockerfile`, `.github/workflows/ci.yml`, `.gitignore`, histórico Git de arquivos sensíveis (`*.env*`, `*secret*`, `*credential*`, `*.pem`, `*.key`).

---

## 2. Metodologia e Ferramentas Utilizadas

| Técnica / Ferramenta | Executada? | Resultado / Observação |
| :--- | :---: | :--- |
| Revisão manual de código-fonte (SAST manual linha a linha) | Sim | Cobertura completa de todos os módulos listados na seção 1 |
| Execução da suíte JUnit/Quarkus (`./mvnw test -B`) | Sim | `22/22` testes passaram; capturou 19 warnings reais de configuração ignorada no Quarkus 4 |
| Varredura estática de sinks XSS/storage/URL no frontend | Sim | Confirmou `innerHTML` sem sanitização em `vet-home.js` e token em `localStorage` |
| Varredura de anotações e filtros de segurança/headers no backend | Sim | Confirmou ausência de headers HTTP de segurança e ausência de rate limiting |
| Auditoria de CSV Injection na base nacional (`48.276` linhas) | Sim | Identificou 30 nomes + 1 e-mail iniciados com `+`/`@` sem escape em planilhas |
| Inspeção de histórico Git para arquivos `.env`/chaves | Sim | Nenhum arquivo `.env` ou chave privada encontrado no histórico Git |
| `semgrep` (SAST automatizado) | Não | Não instalado no ambiente (regra: não instalar sem autorização) |
| `trivy` / `dependency-check` (SCA de CVEs transitivas) | Não | Não instalado no ambiente |
| `gitleaks` (varredura profunda de entropia no histórico Git) | Não | Não instalado no ambiente |
| `OWASP ZAP` (DAST passivo/baseline em servidor HTTPS) | Não | Não instalado e fora de escopo sem ambiente homologado autorizado |

---

## 3. Limitações e Premissas

1. **Sem testes contra produção:** Nenhum teste dinâmico, captura de headers HTTP de produção ou validação de TLS/WAF/firewall no provedor (Render / PostgreSQL gerenciado) foi executado.
2. **Sem análise automatizada de CVEs transitivas:** A avaliação de `OWASP A06` baseou-se nas versões declaradas no `pom.xml` (Quarkus `4.0.1`, Lombok `1.18.38`) e `index.html` (`maplibre-gl@5.3.0`); recomenda-se executar `trivy fs .` ou `OWASP Dependency-Check` no CI para auditoria contínua de transitivas.
3. **Sem alteração da aplicação:** Nenhum arquivo de código-fonte, configuração, banco de dados ou dependência foi modificado durante esta auditoria; apenas os relatórios em `docs/security/` foram gerados.
4. **Confidencialidade:** Nenhum segredo, senha, token ou credencial real foi exposto nos relatórios.
