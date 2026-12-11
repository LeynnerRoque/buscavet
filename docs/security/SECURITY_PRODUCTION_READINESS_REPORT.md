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

## 6 e 7. Testes Executados e Resultados Reais

| Suíte | Comando Executado | Total | Aprov. | Falhos | Ignor. | Observação Real |
| :--- | :--- | ---: | ---: | ---: | ---: | :--- |
| **Java / Quarkus Completo** (`fix/security-production-readiness`) | `.\mvnw.cmd clean verify -B` | **45** | **43** | **0** | **2** | 43/43 testes ativos aprovados (`0` falhas, `0` erros, `0` avisos de config); 2 testes Testcontainers (`redis:7-alpine` e `postgres:16-alpine`) ignorados via `@EnabledIf("isDockerAvailable")` porque Docker daemon não está ativo localmente |
| **Python Calibração + Segurança** | `py -3.13 -m pytest tests/test_geo_calibration.py -v` | **15** | **15** | **0** | **0** | 100% aprovados |
| **Frontend Segurança & Sintaxe** | `node scripts/ci/check_frontend.mjs` | **27 arquivos** | **27** | **0** | **0** | 22 JS + 3 JSON i18n + 2 HTML validados (0 erros) |
| **Docker Build / Testcontainers / Scanners CI** | — | — | — | — | — | **NÃO EXECUTADOS LOCALMENTE** (Docker daemon offline e binários Gitleaks/Semgrep/Trivy/Dependency-Check/ZAP não instalados nesta máquina; prontos no `.github/workflows/ci.yml`) |

---

## 8, 9 e 10. Scanners, Vulnerabilidades Identificadas e Falsos Positivos

- **Scanners integrados ao pipeline:** Gitleaks, Semgrep (`p/owasp-top-ten`, `p/java`, `p/javascript`, `p/python`), Trivy (FS + IaC + imagem Docker), OWASP Dependency-Check (CVSS >= 7) e OWASP ZAP Baseline (`workflow_dispatch` em staging HTTPS).
- **Resultados locais até o momento:** Nenhum achado aberto na verificação estática local de frontend/DOM/storage (`check_frontend.mjs`), nem na suíte de 43 testes Java + 15 Python.
- **Execução real dos scanners externos:** Pendente da primeira execução no GitHub Actions após autorização de push da branch.
- **Falsos positivos / supressões:** `docs/security/owasp-dependency-check-suppressions.xml` iniciado **vazio** (zero exceções amplas).

---

## 11. Riscos Residuais e Dependências Externas (Critérios Abertos)

1. **Validação E2E OIDC Google/Microsoft em HTTPS (`BV-SEC-007`):** requer credenciais reais (`BUSCAVET_GOOGLE_CLIENT_*`, `BUSCAVET_MICROSOFT_CLIENT_*`) e domínio HTTPS de homologação.
2. **Testes reais com containers PostgreSQL 16 e Redis 7 (`BV-SEC-010`, `BV-SEC-021`):** código e testes Testcontainers prontos, mas exigem execução em ambiente com Docker ativo (ex.: GitHub Actions `ubuntu-latest`).
3. **Execução real dos scanners CI (`BV-SEC-022`, `BV-SEC-024`) e OWASP ZAP em homologação HTTPS:** exige push autorizado para disparar o workflow no GitHub Actions e URL de homologação para o ZAP.
4. **Saneamento pré-migração em banco PostgreSQL existente (`BV-SEC-021`):** exige execução manual do script somente leitura `scripts/db/pre_migration_integrity_check.sql` e backup `pg_dump` antes da primeira execução de `V2` no banco alvo.
5. **Provisionamento de segredos de produção:** exige configuração prévia no Secret Manager (`BUSCAVET_JWT_SECRET`, `BUSCAVET_ADMIN_API_TOKEN`, `BUSCAVET_CORS_ORIGINS`, `BUSCAVET_REDIS_URL`, `BUSCAVET_DB_*`).

---

## 12 e 13. Procedimento de Homologação e Checklist de Produção

- Seguir integralmente [`PRODUCTION_ENVIRONMENT_CHECKLIST.md`](./PRODUCTION_ENVIRONMENT_CHECKLIST.md), [`OIDC_CONFIGURATION.md`](./OIDC_CONFIGURATION.md), [`REDIS_DEPLOYMENT.md`](./REDIS_DEPLOYMENT.md) e [`FLYWAY_MIGRATION_GUIDE.md`](./FLYWAY_MIGRATION_GUIDE.md).

---

## 14. Parecer Final de Prontidão

> ### **PARECER: APTA PARA HOMOLOGAÇÃO / AINDA NÃO LIBERADA PARA DEPLOY EM PRODUÇÃO (BLOQUEADORES EXTERNOS PENDENTES)**

**Justificativa objetiva e transparente (conforme Seção 12):**
Todas as implementações técnicas viáveis localmente para as 6 pendências foram concluídas e validadas (`43/43` testes Java/Quarkus ativos + `15/15` Python + `27/27` arquivos de frontend, zero falhas). Contudo, pelos critérios rigorosos de aprovação, a aplicação **não deve ser promovida para `prod` nem publicada em produção** até que sejam executados e aprovados em ambiente com Docker/CI/HTTPS:
1. Execução verde de **todos os jobs do `.github/workflows/ci.yml`** (incluindo PostgreSQL 16 + Redis 7 Testcontainers, `docker build`, Gitleaks, Semgrep, Trivy e OWASP Dependency-Check);
2. Validação E2E real de **OIDC Google e Microsoft em homologação HTTPS**;
3. Execução do **OWASP ZAP Baseline** contra homologação HTTPS;
4. Execução de **`pre_migration_integrity_check.sql` + backup `pg_dump`** no banco PostgreSQL alvo e preenchimento de 100% do [`PRODUCTION_ENVIRONMENT_CHECKLIST.md`](./PRODUCTION_ENVIRONMENT_CHECKLIST.md).

Por esta razão, a branch **`prod` foi mantida congelada e intocada**, sem push e sem deploy.
