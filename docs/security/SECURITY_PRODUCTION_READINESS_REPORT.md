# Relatório de Prontidão para Produção (Production Readiness) — BuscaVet

- **Sistema:** BuscaVet (Java 21 / Quarkus 4.0.1, Arquitetura Hexagonal, Frontend ES Modules + MapLibre GL 5.3.0, Base Nacional CSV + Calibração Geográfica Python 3.13)
- **Branch de Trabalho:** `fix/security-production-readiness` (baseada em `fix/security-hardening` @ `725593b`)
- **Data:** 2026-12-11
- **Status de `prod`:** **CONGELADA / NÃO ATUALIZADA** (`prod` @ `070b5c3` preservada sem alteração e sem deploy até conclusão das validações externas e aprovação formal do checklist de produção)
- **Integridade da Base Nacional:** `data/national/buscavet_estabelecimentos.csv` (48.276 estabelecimentos) e relatórios de calibração preservados **100% intactos**

---

## 1. Estado Inicial das 6 Pendências

Após a remediação dos 4 achados Críticos (`BV-SEC-001` a `004`) e 7 achados Altos (`BV-SEC-005` a `011`), permaneciam 6 pendências estruturais/operacionais para prontidão em produção:

| # | Pendência | Achados Relacionados | Estado Inicial |
| :-: | :--- | :--- | :--- |
| 1 | OIDC Google e Microsoft em HTTPS | `BV-SEC-007` | Sintaxe Quarkus 4 corrigida; faltavam testes negativos abrangentes de callbacks/claims/replay e guia operacional sem segredos |
| 2 | Rate limiting distribuído com Redis | `BV-SEC-010` | Apenas implementação em memória local (`SlidingWindowRateLimiter`), inadequada para múltiplas réplicas |
| 3 | Pinagem Docker por digest SHA-256 | `BV-SEC-018` | Tags mutáveis (`maven:3.9.9-eclipse-temurin-21`, `eclipse-temurin:21-jre`) no `Dockerfile` |
| 4 | Avaliação de `HttpAuthenticationMechanism` | `BV-SEC-020` | Autenticação centralizada em `AuthContextService`; pendente avaliação arquitetural formal |
| 5 | Flyway e integridade referencial PostgreSQL | `BV-SEC-021` | Hibernate `update`, sem migrações versionadas e sem Foreign Keys no banco |
| 6 | Scanners de segurança e DevSecOps no CI | `BV-SEC-022`, `BV-SEC-024` | `.github/workflows/ci.yml` sem Gitleaks, Semgrep, Trivy, OWASP Dependency-Check, OWASP ZAP nem validação automatizada de frontend |

---

## 2. Solução Adotada para Cada Pendência

### Pendência 1 — OIDC Google e Microsoft em HTTPS (`BV-SEC-007`)
- **Revisão efetuada:** Confirmadas diretivas oficiais Quarkus 4 (`quarkus.oidc.google.*` e `quarkus.oidc.microsoft.*` com `pkce-required=true`, `nonce-required=true`, `user-info-required=true`, `force-redirect-https-scheme=${BUSCAVET_FORCE_HTTPS:true}`), `UserInfo` injetado via CDI, obrigatoriedade de `email_verified=true` e bloqueio de vínculo cruzado entre provedores.
- **Testes automatizados adicionados (`OidcAndSessionSecurityTest`):** callback sem `state`/com `state` adulterado, provedor não suportado, `email_verified=false`, tentativa de vínculo cruzado (`GOOGLE` vs `MICROSOFT`), JWT expirado (`exp`), futuro (`nbf`), `iss` incorreto, `aud` incorreto, `alg=none`/`RS256`, replay pós-logout e rotação de segredo (`previousSecret`).
- **Documentação criada:** [`docs/security/OIDC_CONFIGURATION.md`](./OIDC_CONFIGURATION.md) com URLs de callback, variáveis sem segredos e checklist E2E em homologação HTTPS.
- **Dependência externa remanescente:** Execução E2E contra `accounts.google.com` e `login.microsoftonline.com` com credenciais reais em domínio HTTPS de homologação (**não simulada nem marcada como aprovada**).

### Pendência 2 — Rate Limiting Distribuído com Redis (`BV-SEC-010`)
- **Implementação:** Criados [`RedisSlidingWindowRateLimiter.java`](../../src/main/java/br/com/buscavet/infrastructure/security/RedisSlidingWindowRateLimiter.java), [`RateLimiterProducer.java`](../../src/main/java/br/com/buscavet/infrastructure/security/RateLimiterProducer.java) e [`RedisRateLimiterHealthCheck.java`](../../src/main/java/br/com/buscavet/infrastructure/security/RedisRateLimiterHealthCheck.java) preservando integralmente a porta hexagonal [`RateLimiter`](../../src/main/java/br/com/buscavet/domain/repository/RateLimiter.java).
- **Garantias:** Script Lua atômico (`ZREMRANGEBYSCORE` + `ZCARD` + `ZRANGE` + `ZADD` + `PEXPIRE`), TTL automático por janela, chaves anonimizadas via SHA-256 (`buscavet:rl:{bucket}:{hash24}` — zero IP/token/PII), validação *fail-fast* de `BUSCAVET_REDIS_URL` (proíbe fallback silencioso para memória em produção), política explícita **FAIL-CLOSED (`HTTP 503 + Retry-After`)** em `auth` e `admin-reload` e **FAIL-OPEN** (com alerta) em `geocoding`, e readiness check em `GET /q/health/ready`.
- **Documentação criada:** [`docs/security/REDIS_DEPLOYMENT.md`](./REDIS_DEPLOYMENT.md).
- **Validação:** `RedisRateLimiterTest` (2 réplicas concorrentes em 20 threads, TTL, higiene de chaves, queda com *fail-closed*/*fail-open*, recuperação após reconexão e *fail-fast* de configuração aprovados localmente; teste com container `redis:7-alpine` pronto via Testcontainers para execução automática no CI Ubuntu com Docker).

### Pendência 3 — Pinagem Docker por Digest SHA-256 (`BV-SEC-018`)
- **Digests consultados diretamente na API oficial do Docker Hub Registry v2 (`https://registry-1.docker.io/v2/...`) em 2026-12-11 (índices multi-arch `linux/amd64` + `linux/arm64`):**
  - `maven:3.9.9-eclipse-temurin-21@sha256:3a4ab3276a087bf276f79cae96b1af04f53731bec53fb2e651aca79e4b10211e`
    - `linux/amd64`: `sha256:4f991cd094285b7e67afeaab05d21bae63bfc81ac94a7c2527dff13851d3188c`
    - `linux/arm64`: `sha256:f91786bcb8aef0cc7c9958429676e78c0ab1c6b8aa36ea5160546495c394b527`
  - `eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b`
    - `linux/amd64`: `sha256:aefbdc418c9bc16e06e91394d74dfd3bb2084a59b9e6c0f4e2a87beff5d5cc0e`
    - `linux/arm64`: `sha256:a537de6c822c90df73cdb163e26947a99d80ee0488ce7904bd33ac8ccddcafc0`
- **Verificação:** `Dockerfile` preservado com `COPY` local, `mvn -B clean verify`, `USER 185`, `.dockerignore` restritivo e zero segredos na imagem. *Nota:* build efetivo da imagem Docker (`docker build`) é executado no job `sca-trivy` do CI (Docker daemon local estava inativo nesta estação Windows).

### Pendência 4 — Avaliação Técnica de `HttpAuthenticationMechanism` (`BV-SEC-020` — ADR)

#### Análise Comparativa
| Critério | Arquitetura Atual (`AuthContextService` + `SessionTokenService` + `CsrfProtectionFilter`) | Custom `HttpAuthenticationMechanism` + `@Authenticated` / `@RolesAllowed` | `quarkus-smallrye-jwt` com extração de cookie |
| :--- | :--- | :--- | :--- |
| **Compatibilidade com Quarkus OIDC (`google`/`microsoft`)** | **Alta (sem conflito):** `OidcAuthenticationMechanism` atua exclusivamente nos callbacks `@Tenant` | **Risco médio-alto:** múltiplos `HttpAuthenticationMechanism` competem por prioridade/challenge (risco de `302` OIDC em chamadas REST ou quebra de callback) | **Média:** requer configuração adicional para evitar interceptação de `id_token`/OIDC |
| **Revogação server-side de `jti` (PostgreSQL)** | **Nativa e testada** (`JpaTokenRevocationRepository` + cache) | Exigiria integrar chamada JPA/bloqueante dentro do `SecurityIdentityAugmentor` reativo | Não suporta revogação stateful out-of-the-box sem augmentor customizado |
| **Integração com Double-Submit CSRF** | **Desacoplada e validada** (`CsrfProtectionFilter`) | Exige reordenar prioridades com filtros JAX-RS/Vert.x | Igual |
| **Rotação de chave (`previousSecret`) + `X-Admin-Token`** | **Nativa e testada** (comparação em tempo constante) | Exige mecanismo composto customizado para Bearer + Cookie + `X-Admin-Token` | Não suporta `X-Admin-Token` nativamente |
| **Risco de regressão funcional** | **Zero** (100% testado com 43 testes locais) | **Alto** (reescrita de camada crítica de autenticação) | **Médio-Alto** |

#### Decisão Arquitetural (ADR)
**DECISÃO: MANTER a arquitetura atual baseada em `AuthContextService` + `SessionTokenService` + `CsrfProtectionFilter`, reforçada por teste automatizado *fail-closed* de inventário de endpoints (`OidcAndSessionSecurityTest#enforcesFailClosedGuardrailAcrossAllPrivateAndAdminEndpointsAndExposesReadinessHealth`).**

**Justificativa:** A arquitetura atual já atende integralmente aos requisitos de confidencialidade, revogação, rotação de chaves, CSRF e isolamento por conta, sem conflitar com o `OidcAuthenticationMechanism` dos tenants Google/Microsoft. Reescrever o mecanismo agora introduziria risco desnecessário sem eliminar nenhuma vulnerabilidade aberta. O guardrail automatizado mitiga o risco original (`BV-SEC-020`) de exposição acidental *fail-open*.

### Pendência 5 — Flyway e Integridade Referencial PostgreSQL (`BV-SEC-021`)
- **Migrações criadas:** [`V1__initial_schema.sql`](../../src/main/resources/db/migration/V1__initial_schema.sql) (idempotente `CREATE TABLE IF NOT EXISTS` com placeholder `${json_type}` = `jsonb` no PostgreSQL e `json` no H2) e [`V2__add_referential_integrity_and_indexes.sql`](../../src/main/resources/db/migration/V2__add_referential_integrity_and_indexes.sql) (8 índices + 5 Foreign Keys explícitas: `CASCADE` em `vet_profiles`/`vet_service_requests`/`vet_specialties.vet_id`, `SET NULL` em `vets.owner_account_id`, `RESTRICT` em `vet_specialties.specialty_id`).
- **Saneamento não-destrutivo:** Criado [`scripts/db/pre_migration_integrity_check.sql`](../../scripts/db/pre_migration_integrity_check.sql) (somente leitura) e [`docs/security/FLYWAY_MIGRATION_GUIDE.md`](./FLYWAY_MIGRATION_GUIDE.md) com procedimento de backup, diagnóstico, saneamento manual e rollback documentado.
- **Configuração:** `quarkus.hibernate-orm.schema-management.strategy=${BUSCAVET_SCHEMA_STRATEGY:validate}`, `quarkus.flyway.baseline-on-migrate=true`, `quarkus.flyway.baseline-version=1`.
- **Validação:** `FlywayMigrationAndIntegrityTest` validou V1+V2 com Hibernate `validate`, violação de FK em órfãos, `ON DELETE CASCADE`, `ON DELETE SET NULL`, migração de banco pré-populado via `baselineOnMigrate` e reinicialização idempotente em H2 `MODE=PostgreSQL`. O teste contra container `postgres:16-alpine` (Testcontainers) está pronto para execução automática no CI Ubuntu (não executado localmente porque o Docker daemon não está em execução nesta máquina).

### Pendência 6 — Scanners de Segurança e DevSecOps no CI (`BV-SEC-022`, `BV-SEC-024`)
- **Workflow atualizado:** [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) com 6 jobs: `build-and-test` (Java + Testcontainers + Python + Node.js frontend), `secret-scan-gitleaks`, `sast-semgrep`, `sca-trivy` (filesystem + imagem Docker), `sca-dependency-check` (CVSS >= 7 com [`owasp-dependency-check-suppressions.xml`](./owasp-dependency-check-suppressions.xml) vazio/governado) e `dast-zap-staging` (somente `workflow_dispatch` com guardrail bloqueando produção).
- **Script reutilizável de frontend:** [`scripts/ci/check_frontend.mjs`](../../scripts/ci/check_frontend.mjs).
- **Documentação criada:** [`docs/security/SECURITY_CI_GUIDE.md`](./SECURITY_CI_GUIDE.md).

---

## 3. Arquivos Criados e Modificados nesta Fase

### Criados (16 arquivos)
- `src/main/java/br/com/buscavet/infrastructure/security/RedisSlidingWindowRateLimiter.java`
- `src/main/java/br/com/buscavet/infrastructure/security/RateLimiterProducer.java`
- `src/main/java/br/com/buscavet/infrastructure/security/RedisRateLimiterHealthCheck.java`
- `src/main/resources/db/migration/V1__initial_schema.sql`
- `src/main/resources/db/migration/V2__add_referential_integrity_and_indexes.sql`
- `scripts/db/pre_migration_integrity_check.sql`
- `scripts/ci/check_frontend.mjs`
- `src/test/java/br/com/buscavet/security/OidcAndSessionSecurityTest.java`
- `src/test/java/br/com/buscavet/security/RedisRateLimiterTest.java`
- `src/test/java/br/com/buscavet/security/FlywayMigrationAndIntegrityTest.java`
- `docs/security/OIDC_CONFIGURATION.md`
- `docs/security/REDIS_DEPLOYMENT.md`
- `docs/security/FLYWAY_MIGRATION_GUIDE.md`
- `docs/security/SECURITY_CI_GUIDE.md`
- `docs/security/PRODUCTION_ENVIRONMENT_CHECKLIST.md`
- `docs/security/SECURITY_PRODUCTION_READINESS_REPORT.md`
- `docs/security/owasp-dependency-check-suppressions.xml`

### Modificados (7 arquivos)
- `Dockerfile` (pinagem SHA-256 oficial multi-arch)
- `pom.xml` (extensões Quarkus 4.0.1 gerenciadas pelo BOM)
- `src/main/resources/application.properties` (Flyway, Hibernate `validate`, Redis, fail-closed buckets)
- `src/main/java/br/com/buscavet/domain/repository/RateLimiter.java`
- `src/main/java/br/com/buscavet/infrastructure/security/SlidingWindowRateLimiter.java`
- `src/main/java/br/com/buscavet/interfaces/rest/filter/RateLimitFilter.java`
- `.github/workflows/ci.yml` (+ atualizações em `SECURITY_FINAL_INTEGRATION_REPORT.md`, `SECURITY_FINDINGS.csv`, `SECURITY_BRANCH_INTEGRATION.md`)

---

## 4. Dependências Adicionadas e Justificativas

Todas gerenciadas pelo BOM oficial `io.quarkus.platform:quarkus-bom:4.0.1`:
1. `io.quarkus:quarkus-redis-client` — cliente Redis reativo/imperativo nativo do Quarkus 4 para execução de Lua atômico (`EVAL`) no rate limiter distribuído.
2. `io.quarkus:quarkus-flyway` + `org.flywaydb:flyway-database-postgresql` (`13.12.2`) — migrações versionadas e não-destrutivas com integridade referencial em PostgreSQL/H2.
3. `io.quarkus:quarkus-smallrye-health` — exposição de `/q/health/ready` para monitoramento do backend Redis e prontidão da aplicação.
4. `org.testcontainers:testcontainers-postgresql` (`<scope>test</scope>`) — testes de integração reais com containers PostgreSQL 16 e Redis 7 em ambientes com Docker (CI/estação).

---

## 5. Configurações Necessárias

Ver lista completa e validável em [`PRODUCTION_ENVIRONMENT_CHECKLIST.md`](./PRODUCTION_ENVIRONMENT_CHECKLIST.md), [`OIDC_CONFIGURATION.md`](./OIDC_CONFIGURATION.md), [`REDIS_DEPLOYMENT.md`](./REDIS_DEPLOYMENT.md) e [`FLYWAY_MIGRATION_GUIDE.md`](./FLYWAY_MIGRATION_GUIDE.md).

---

## 6 e 7. Testes Executados e Resultados Reais (Local + GitHub Actions CI)

### A. Validação Remota no GitHub Actions — Branch `fix/security-production-readiness`
**Execução final aprovada:** Run [`48829979821`](https://github.com/LeynnerRoque/buscavet/actions/runs/48829979821) (commit `55ae544`, `conclusion=success`)

| Job / Verificação | Job ID (GitHub Actions) | Resultado Real | Evidência / Observação |
| :--- | :--- | :---: | :--- |
| **Build, Java/Quarkus (`./mvnw clean verify -B`)** | `150141435383` (step 04) | **SUCCESS** | Todos os **45/45 testes** executados no Ubuntu com Docker ativo (incluindo **PostgreSQL 16 Testcontainers** + **Redis 7 Testcontainers** + Flyway V1/V2 + Hibernate `validate`) |
| **Testes Python (`pytest tests/test_geo_calibration.py -v`)** | `150141435383` (step 06) | **SUCCESS** | `15/15` aprovados com `openpyxl`, `duckdb`, `osmium`, `shapely` |
| **Validação Frontend (`node scripts/ci/check_frontend.mjs`)** | `150141435383` (step 08) | **SUCCESS** | `22 JS / 3 JSON / 2 HTML`, `0` erros, `0` usos de `innerHTML` em todo o frontend |
| **Secret Scan (Gitleaks)** | `150141434857` | **SUCCESS** | Histórico completo (`fetch-depth: 0`) limpo — zero segredos vazados |
| **SAST (Semgrep OWASP/Java/JS/Python/YAML)** | `150141435168` | **SUCCESS** | Zero achados severidade `ERROR` em `src/`, `scripts/`, `Dockerfile` e `.github/workflows/` |
| **Trivy Filesystem & IaC Scan (`CRITICAL,HIGH`)** | `150141434437` (step 03) | **SUCCESS** | Zero vulnerabilidades, misconfigs ou segredos `CRITICAL`/`HIGH` |
| **Docker Build (SHA-256 digests + `HEALTHCHECK` + `USER 185`)** | `150141434437` (step 04) | **SUCCESS** | Imagem `buscavet:ci-scan` construída com sucesso (sem push) |
| **Trivy Docker Image Scan (`CRITICAL,HIGH`)** | `150141434437` (step 05) | **SUCCESS** | Zero CVEs `CRITICAL`/`HIGH` na imagem final após patch de SO (`CVE-2026-136270` corrigido) |
| **OWASP Dependency-Check (Maven CVEs)** | `150141435010` | **SUCCESS** | Zero CVEs com `CVSS >= 7.0` (`owasp-dependency-check-suppressions.xml` vazio) |
| **OWASP ZAP Baseline (Staging HTTPS)** | `150141437287` | **SKIPPED** | Aguardando disparo manual (`workflow_dispatch`) com URL HTTPS de homologação autorizada |

### B. Evolução das Execuções do CI e Correções Reais Aplicadas (Sem Desabilitar Verificações)
| Run ID | Commit | Conclusão | Achado Real Identificado pelo CI | Correção Aplicada |
| :--- | :--- | :---: | :--- | :--- |
| `48810050737` | `594c3a3` | `failure` | Tag `aquasecurity/trivy-action@0.28.0` inexistente; `pytest` sem `duckdb`/`osmium`/`shapely`; Semgrep retornou exit 1 | Atualizado Trivy para `v0.36.0` (e ZAP `v0.15.0`); instaladas dependências Python completas; adicionada emissão de anotações SARIF (`953890b`) |
| `48811264632` | `953890b` | `failure` | **Semgrep (achado real):** `yaml.github-actions.security.run-shell-injection` em `.github/workflows/ci.yml:210` (`${{ inputs.staging_url }}` em `run:`); **Trivy:** SARIF sem `limit-severities-for-sarif: true` falhou em `LOW DS-0026` (`HEALTHCHECK`) | Substituída interpolação por `env: TARGET: ${{ inputs.staging_url }}`; adicionado `HEALTHCHECK` em `/q/health/live` no `Dockerfile`; habilitado `limit-severities-for-sarif: true` (`89b148d`) |
| `48829154430` | `89b148d` | `failure` | **Trivy Docker Image (CVE real):** `CVE-2026-136270` (`HIGH`) em `libc6`/`libc-bin`/`locales`/`libc-gconv-modules-extra` `2.43-2ubuntu2.7` → fix em `2.43-2ubuntu2.8` | Aplicado `apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/*` no estágio runtime do `Dockerfile` (`55ae544`) |
| `48829979821` | `55ae544` | **`success`** | **0 falhas / 0 achados bloqueantes em todos os 5 jobs ativos** | Validado integralmente |

### C. Validação Local (Estação Windows)
| Suíte | Comando Executado | Total | Aprov. | Falhos | Ignor. | Observação Real |
| :--- | :--- | ---: | ---: | ---: | ---: | :--- |
| **Java / Quarkus Local** | `.\mvnw.cmd clean verify -B` | **45** | **43** | **0** | **2** | 2 testes Testcontainers (`redis:7-alpine` e `postgres:16-alpine`) executados e aprovados no CI Ubuntu (`48829979821`) |
| **Python Local** | `py -3.13 -m pytest tests/test_geo_calibration.py -v` | **15** | **15** | **0** | **0** | 100% aprovados |
| **Frontend Local** | `node scripts/ci/check_frontend.mjs` | **27 arquivos** | **27** | **0** | **0** | 22 JS + 3 JSON i18n + 2 HTML (0 erros) |

---

## 8, 9 e 10. Scanners, Vulnerabilidades Identificadas e Falsos Positivos

- **Scanners efetivamente executados e aprovados na Run `48829979821`:**
  1. **Gitleaks (`gitleaks-action@v2`):** `0` segredos no histórico completo.
  2. **Semgrep (`p/owasp-top-ten`, `p/java`, `p/javascript`, `p/python`):** `1` achado real encontrado na Run `48811264632` (`yaml.github-actions.security.run-shell-injection` em `.github/workflows/ci.yml`), corrigido em `89b148d`; `0` achados na Run `48829979821`.
  3. **Trivy Filesystem & IaC (`trivy-action@v0.36.0`):** `0` achados `CRITICAL`/`HIGH`; `DS-0026` (`LOW`) no `Dockerfile` principal mitigado com `HEALTHCHECK`.
  4. **Trivy Docker Image (`trivy-action@v0.36.0`):** `1` CVE real `HIGH` encontrado na Run `48829154430` (`CVE-2026-136270` em `glibc`/`libc6` `2.43-2ubuntu2.7`), corrigido com upgrade de segurança na imagem runtime (`55ae544`); `0` achados `CRITICAL`/`HIGH` na Run `48829979821`.
  5. **OWASP Dependency-Check:** `0` CVEs com `CVSS >= 7.0`.
  6. **OWASP ZAP Baseline:** configurado e aguardando URL HTTPS de homologação autorizada (`workflow_dispatch`).
- **Falsos positivos / supressões:** `docs/security/owasp-dependency-check-suppressions.xml` permanece **vazio** (nenhuma supressão foi necessária).

---

## 11. Riscos Residuais e Dependências Externas (Etapas 3, 4 e 5 Pendentes de Ambiente de Homologação)

1. **Etapa 3 — Cópia do banco PostgreSQL de homologação (`BV-SEC-021`):** embora `V1` + `V2` tenham sido validados contra container **PostgreSQL 16 real** no CI (`48829979821`), a execução de `pre_migration_integrity_check.sql`, backup `pg_dump` e validação de restauração contra uma **cópia dos dados reais de homologação** permanece pendente porque `BUSCAVET_DB_URL` e `psql`/`pg_dump` não estão provisionados nesta estação.
2. **Etapa 4 — OIDC Google e Microsoft reais em HTTPS (`BV-SEC-007`):** testes negativos de callbacks/claims/replay aprovados no CI, porém o teste E2E real contra `accounts.google.com` e `login.microsoftonline.com` permanece pendente de credenciais autorizadas (`BUSCAVET_GOOGLE_CLIENT_*`, `BUSCAVET_MICROSOFT_CLIENT_*`) e domínio HTTPS de homologação.
3. **Etapa 5 — OWASP ZAP Baseline em homologação HTTPS (`BV-SEC-024`):** workflow `dast-zap-staging` pronto com guardrail anti-produção; aguarda URL HTTPS de homologação (`staging_url`) para disparo manual e triagem de alertas.
4. **Provisionamento de segredos de produção:** `BUSCAVET_JWT_SECRET`, `BUSCAVET_ADMIN_API_TOKEN`, `BUSCAVET_CORS_ORIGINS`, `BUSCAVET_REDIS_URL` (`rediss://`) e `BUSCAVET_DB_*` permanecem sob responsabilidade operacional antes de qualquer deploy.

---

## 12 e 13. Procedimento de Homologação e Checklist de Produção

- Seguir integralmente [`PRODUCTION_ENVIRONMENT_CHECKLIST.md`](./PRODUCTION_ENVIRONMENT_CHECKLIST.md), [`OIDC_CONFIGURATION.md`](./OIDC_CONFIGURATION.md), [`REDIS_DEPLOYMENT.md`](./REDIS_DEPLOYMENT.md) e [`FLYWAY_MIGRATION_GUIDE.md`](./FLYWAY_MIGRATION_GUIDE.md).

---

## 14. Parecer Final de Prontidão

> ### **PARECER: CI/DEVSECOPS 100% APROVADO (COM DOCKER, POSTGRESQL 16 E REDIS 7 REAIS) — APTA PARA HOMOLOGAÇÃO; DEPLOY EM PRODUÇÃO CONDICIONADO ÀS ETAPAS 3, 4 E 5 EM HOMOLOGAÇÃO HTTPS**

**Evidência objetiva:**
- **Concluídos e comprovados remotamente (Run `48829979821`):** Build Maven + 45/45 testes incluindo **PostgreSQL 16 Testcontainers** e **Redis 7 Testcontainers**, Python 15/15, Frontend 27/27, **Docker build** com digests SHA-256 + `HEALTHCHECK` + `USER 185`, **Gitleaks**, **Semgrep**, **Trivy Filesystem**, **Trivy Docker Image** (`CVE-2026-136270` corrigido) e **OWASP Dependency-Check** — **100% verdes sem desabilitar verificações**.
- **Pendentes de infraestrutura externa (não simulados):** (1) auditoria `pre_migration_integrity_check.sql` + `pg_dump`/restore em cópia do banco real de homologação, (2) login E2E OIDC Google/Microsoft em domínio HTTPS de homologação e (3) execução do `OWASP ZAP Baseline` contra homologação HTTPS.

As branches **`dev`**, **`main`** e **`prod`** permanecem **intactas e sem merge/deploy**, aguardando sua autorização explícita.
