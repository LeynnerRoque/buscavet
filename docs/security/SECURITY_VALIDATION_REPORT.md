# Relatório de Validação de Segurança — BuscaVet (`fix/security-hardening`)

- **Data da Validação:** 2026-12-11
- **Branches Validadas:** `fix/security-hardening` (`f4dec1b`), `dev` (`01e009c`), `main` (`83d516c`), `prod` (`8cfbeef`) — todas locais, sem deploy automático
- **Ambiente de Execução:** Windows, OpenJDK 21.0.13 (Eclipse Adoptium), Quarkus 4.0.1, Python 3.13.7 + pytest 9.2.0, Node.js v22.18.0

---

## 1. Resumo dos Testes Executados (Idêntico nas 4 Branches)

| Suíte / Comando | Escopo | Executados | Aprovados | Falhas | Erros | Ignorados | Resultado |
| :--- | :--- | ---: | ---: | ---: | ---: | ---: | :---: |
| `.\mvnw.cmd clean verify -B` | Backend completo (domínio, CSV nacional, Overpass, REST, segurança, E2E portal e empacotamento Quarkus) | **35** | **35** | 0 | 0 | 0 | **APROVADO** |
| `py -3.13 -m pytest tests/test_geo_calibration.py -v` | Calibração geográfica + XSS/SRI em `audit_viewer.html` + neutralização de fórmulas CSV/XLSX | **15** | **15** | 0 | 0 | 0 | **APROVADO** |
| `node check_frontend.mjs` (Node v22.18.0) | Sintaxe JS (`--check`), grafo de imports/exports ESM, paridade JSON i18n (`pt-BR`, `en`, `es`) e HTML SRI/CSP | **27 arquivos** | **27** | 0 | 0 | 0 | **APROVADO** |
| **Total Geral** | **Java/Quarkus + Python + Frontend (x4 branches)** | **50 testes + 27 arquivos** | **100%** | **0** | **0** | **0** | **100% APROVADO** |

### Detalhamento por Classe de Teste (Java / Quarkus)
1. `br.com.buscavet.interfaces.rest.VeterinarianResourceTest` — **9/9 aprovados** (listagem, detalhes, raio, 404, rejeição de mutações anônimas `401` e de terceiros `403`, criação autenticada, validação/duplicidade `409`/`400`, atualização/exclusão pelo proprietário, validação de geocodificação).
2. `br.com.buscavet.interfaces.rest.VeterinaryEstablishmentResourceTest` — **4/4 aprovados** (busca por proximidade, filtros combinados, viewport/bounds, status e validação de parâmetros).
3. `br.com.buscavet.security.SecurityHardeningTest` — **10/10 aprovados**:
   - `oidcExchangeEndpointIsRemovedAndUnverifiedOrCrossProviderOidcIsBlocked` (`BV-SEC-001`, `BV-SEC-007`)
   - `rejectsWeakOrPlaceholderJwtSecretInProductionModeAndRejectsForgedLegacyTokens` (`BV-SEC-002`)
   - `enforcesCsrfProtectionOnCookieMutationsAndRevokesSessionOnLogout` (`BV-SEC-003`, `BV-SEC-008`)
   - `frontendFilesHaveNoUnsafeInnerHtmlOrLocalStorageAuthTokensAndHaveMapLibreSri` (`BV-SEC-003`, `BV-SEC-011`, `BV-SEC-016`)
   - `sensitiveDtosAndModelsRedactPasswordsHashesAndTokensInToString` (`BV-SEC-006`)
   - `corsAllowsConfiguredOriginAndBlocksUntrustedOrigin` (`BV-SEC-009`)
   - `responsesIncludeSecurityHeadersHstsOnHttpsAndNoStoreOnPrivateEndpoints` (`BV-SEC-011`)
   - `enforcesAccountIsolationInputValidationPrivacyAndCleanProfileDeletion` (`BV-SEC-014`, `BV-SEC-015`, `BV-SEC-021`)
   - `csvParserSanitizesDangerousWebsiteSchemes` (`BV-SEC-017`)
   - `validatesEndToEndLoginPortalScheduleInsurancesAndStaticHeaders` (Regressão funcional E2E: páginas estáticas + CSP/no-store, login, anti-enumeração `400`, agenda semanal, convênios e solicitações)
4. `br.com.buscavet.security.AdminReloadAndRateLimitSecurityTest` — **2/2 aprovados** (perfil isolado `StrictLimitsProfile`):
   - `protectsEstablishmentsReloadForAdminOnlyAndEnforcesCooldown` (`BV-SEC-005`: `401` anônimo, `403` VET, `401` token inválido, `200` `X-Admin-Token` válido, `429` + `Retry-After` em repetição)
   - `rateLimitsExcessiveLoginAttemptsWith429AndRetryAfter` (`BV-SEC-010`: 3 tentativas `401` + 4ª tentativa bloqueada com `429` + `Retry-After`)
5. `br.com.buscavet.domain.service.DistanceCalculatorTest` — **3/3 aprovados**
6. `br.com.buscavet.domain.service.OpeningHoursEvaluatorTest` — **3/3 aprovados**
7. `br.com.buscavet.infrastructure.overpass.OpenStreetMapVeterinaryAdapterTest` — **1/1 aprovado**
8. `br.com.buscavet.infrastructure.persistence.csv.CsvVeterinaryEstablishmentRepositoryTest` — **3/3 aprovados** (incluindo carga integral dos `48.276` estabelecimentos da base nacional intacta)

### Verificação de Configuração e Dependências
- **Configuração Quarkus 4:** Boot de testes e empacotamento `quarkus:build` executados com **zero** warnings `Unrecognized configuration property` para OIDC, CORS e Swagger UI, e **zero** avisos do `EndpointIndexer`.
- **Dependências runtime empacotadas (`target/quarkus-app/lib/main/`):**
  - Removidas `quarkus-smallrye-jwt` e `quarkus-smallrye-jwt-build` não utilizadas do `pom.xml`.
  - Artefatos principais alinhados ao BOM `io.quarkus.platform:quarkus-bom:4.0.1` (`quarkus 4.0.1`, `netty 4.2.20.Final`, `vertx 5.2.3`, `postgresql 42.7.14`, `jackson 3.1.8`, `hibernate-core 8.0.0.CR2`, `jose4j 0.9.7`).
  - *Nota honesta de SCA:* scanners externos (`trivy`, `dependency-check`, `semgrep`, `gitleaks`, `OWASP ZAP`) não estão instalados nesta máquina local; a varredura SCA/CVE automatizada continua registrada como pendência de pipeline/homologação.

---

## 2. Verificação de Integridade de Dados
- `data/national/buscavet_estabelecimentos.csv`: **não modificado** (48.276 estabelecimentos carregados com sucesso nos testes).
- Arquivos em `data/calibration/reports/*`: **não modificados**.
- Branch `main` (`6bedb25`): **preservada intacta**.

---

## 3. Riscos Residuais e Pendências Operacionais

1. **Rate limiting em multi-instância (`BV-SEC-010`):** a implementação atual (`SlidingWindowRateLimiter`) é em memória local, adequada para instância única; para escalonamento horizontal com múltiplas réplicas, recomenda-se acoplar um adaptador Redis à porta hexagonal `RateLimiter`.
2. **Validação E2E OIDC Google/Microsoft (`BV-SEC-007`):** propriedades corrigidas para o padrão Quarkus 4 e lógica de `email_verified`/conflito de provedor validada por testes unitários, porém o handshake real com `accounts.google.com` e `login.microsoftonline.com` depende de credenciais válidas e callback HTTPS em homologação.
3. **Provisionamento de variáveis obrigatórias em produção (`BV-SEC-002`, `005`, `009`):** antes de subir em produção, configurar no provedor de hospedagem:
   - `BUSCAVET_JWT_SECRET` (segredo criptográfico aleatório `>= 32 bytes`)
   - `BUSCAVET_ADMIN_API_TOKEN` (segredo administrativo dedicado)
   - `BUSCAVET_CORS_ORIGINS` (domínio HTTPS oficial do BuscaVet)
   - `BUSCAVET_DB_URL`, `BUSCAVET_DB_USER`, `BUSCAVET_DB_PASSWORD`
4. **Evoluções estruturais P3 (não executadas nesta etapa por política não-destrutiva):**
   - `BV-SEC-018`: pinar digests `@sha256:...` das imagens base no `Dockerfile`.
   - `BV-SEC-020`: evoluir `AuthContextService` para `HttpAuthenticationMechanism` nativo do Quarkus Security.
   - `BV-SEC-021`: adotar Flyway + Foreign Keys (`ON DELETE CASCADE`) + `schema-management.strategy=validate` em janela controlada de migração PostgreSQL.
   - `BV-SEC-022` / `BV-SEC-024`: adicionar scanners Trivy/Gitleaks/Semgrep no CI e rodar OWASP ZAP baseline em homologação HTTPS.

---

## 4. Parecer Pós-Remediação

> ### **Classificação Atualizada: APTA PARA HOMOLOGAÇÃO E DISPONIBILIZAÇÃO CONDICIONADA ÀS VARIÁVEIS DE AMBIENTE E VALIDAÇÃO E2E OIDC/DAST**

Todas as 4 vulnerabilidades Críticas (P0) e 7 vulnerabilidades Altas (P1) foram eliminadas/mitigadas e verificadas por testes automatizados sem regressões funcionais.
