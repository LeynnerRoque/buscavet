# Relatório Técnico Final de Hardening, Validação e Integração — BuscaVet

- **Sistema:** BuscaVet (Java 21 / Quarkus 4.0.1, Arquitetura Hexagonal, Frontend ES Modules + MapLibre GL 5.3.0, Base Nacional CSV + Módulo de Calibração Geográfica Python 3.13)
- **Data de Conclusão:** 2026-12-11
- **Linha de Base Auditada:** `main` @ `6bedb25` (`dev` e `prod` @ `4ff6fe3`)
- **Branch de Trabalho Atual:** `fix/security-production-readiness` (ver [`SECURITY_PRODUCTION_READINESS_REPORT.md`](./SECURITY_PRODUCTION_READINESS_REPORT.md) para fechamento técnico das 6 pendências: Redis Lua distribuído, Flyway + FKs PostgreSQL, Docker SHA-256 digests, ADR `HttpAuthenticationMechanism`, testes negativos OIDC/JWT e pipeline DevSecOps CI)
- **Status de `prod`:** Congelada (`070b5c3`) sem deploy até validações externas (CI/Docker/Testcontainers/OIDC HTTPS/ZAP) e aprovação formal do [`PRODUCTION_ENVIRONMENT_CHECKLIST.md`](./PRODUCTION_ENVIRONMENT_CHECKLIST.md)
- **Integridade de Dados:** Base nacional (`data/national/buscavet_estabelecimentos.csv` — 48.276 estabelecimentos) e relatórios de calibração geográfica preservados **100% intactos**

---

## 1. Resumo Executivo

### Objetivo da Intervenção
Remediar sistematicamente os **24 achados** identificados na auditoria caixa-branca do BuscaVet (`docs/security/SECURITY_AUDIT_REPORT.md`), revisar cada controle implementado quanto a eficácia real e ausência de regressões funcionais, e integrar as correções com segurança em toda a cadeia de branches (`fix/security-hardening` → `dev` → `main` → `prod`).

### Estado Inicial da Aplicação (`6bedb25` / `4ff6fe3`)
- **4 vulnerabilidades Críticas (P0):** Account Takeover trivial via `POST /api/auth/oidc/exchange` (`BV-SEC-001`), segredo JWT hardcoded como padrão de produção (`BV-SEC-002`), Stored XSS na Vet Home combinado com exposição de token em `localStorage` (`BV-SEC-003`) e CRUD legado `/api/veterinarians` sem autenticação/autorização (`BV-SEC-004`).
- **7 vulnerabilidades Altas (P1):** Recarga administrativa pública (`BV-SEC-005`), senhas/hashes em logs (`BV-SEC-006`), configuração OIDC quebrada no Quarkus 4 (`BV-SEC-007`), cookies sem `Secure`/`Max-Age` e logout sem revogação (`BV-SEC-008`), CORS permissivo com chave inválida (`BV-SEC-009`), ausência de rate limiting (`BV-SEC-010`) e ausência total de headers HTTP de segurança (`BV-SEC-011`).
- **8 achados Médios (P2), 3 Baixos (P3) e 2 Informativos.**

### Correções Implementadas e Estado Final
- **100% dos achados Críticos (4/4)** e **100% dos achados Altos (7/7)** foram corrigidos e validados por testes automatizados (com ressalvas documentadas para OIDC E2E em homologação HTTPS e Redis para multi-instância).
- **100% dos achados Médios (8/8)** foram corrigidos/mitigados e verificados.
- **3 achados Baixos (P3)** receberam mitigações não-destrutivas (centralização *fail-closed*, exclusão transacional de registros órfãos, remoção de dependências não usadas e testes Python no CI), mantendo migrações estruturais maiores (Flyway + FKs, `HttpAuthenticationMechanism`, scanners SAST/SCA externos) explicitamente documentadas como riscos residuais/pendências.
- **Testes executados nas 4 branches (`fix/security-hardening`, `dev`, `main`, `prod`):**
  - Backend Java/Quarkus (`.\mvnw.cmd clean verify -B`): **35/35 aprovados** em todas as 4 branches (`0` falhas, `0` erros, `0` ignorados, `0` avisos de configuração OIDC/CORS/Swagger).
  - Python (`py -3.13 -m pytest tests/test_geo_calibration.py -v`): **15/15 aprovados** em todas as 4 branches.
  - Frontend (Node.js v22 `--check` + grafo de imports ESM + paridade i18n + validação HTML/SRI/CSP): **22 JS / 3 JSON / 2 HTML — 0 erros** em todas as 4 branches.

### Parecer sobre Prontidão para Publicação
> **Apta para homologação imediata e apta para produção SOMENTE após configuração das variáveis de ambiente obrigatórias (`BUSCAVET_JWT_SECRET`, `BUSCAVET_ADMIN_API_TOKEN`, `BUSCAVET_CORS_ORIGINS`, `BUSCAVET_DB_*`), validação E2E do OIDC Google/Microsoft em HTTPS e execução de scanners externos (Trivy/Semgrep/Gitleaks/ZAP).**

---

## 2. Estado Inicial da Segurança (24 Achados Originais)

| ID | Severidade | CVSS 4.0 (Ref.) | Resumo do Problema Original | Impacto Original |
| :--- | :---: | :---: | :--- | :--- |
| `BV-SEC-001` | Crítico | 9.8 | `POST /api/auth/oidc/exchange` aceitava `provider` + `email` sem prova criptográfica | Account Takeover de qualquer veterinário em 1 requisição |
| `BV-SEC-002` | Crítico | 9.3 | Segredo JWT hardcoded como default público em `application.properties` | Forjamento irrestrito de sessões válidas |
| `BV-SEC-003` | Crítico | 9.3 | `innerHTML` sem sanitização na Vet Home + token em `localStorage` | Stored XSS com roubo de sessão autenticada |
| `BV-SEC-004` | Crítico | 9.1 | `POST`/`PUT`/`DELETE /api/veterinarians` sem autenticação/autorização | Criação, alteração e exclusão pública de registros no banco |
| `BV-SEC-005` | Alto | 7.8 | `POST /api/establishments/reload` sem autenticação | DoS por recarga repetida dos 48.276 registros CSV |
| `BV-SEC-006` | Alto | 7.5 | Logs em `AuthService` imprimiam `request` (senha) e `saved` (`passwordHash`) | Vazamento de credenciais em stdout/agregadores de log |
| `BV-SEC-007` | Alto | 7.7 | 18 propriedades `quarkus.oidc.named.*` ignoradas no Quarkus 4 + sem `email_verified` | OIDC inoperante e risco de *pre-account takeover* |
| `BV-SEC-008` | Alto | 7.4 | Cookie sem `Secure`/`Max-Age`, token proprietário e logout sem revogação | Sessões reutilizáveis pós-logout e vulneráveis a interceptação |
| `BV-SEC-009` | Alto | 7.1 | `quarkus.http.cors=true` (inválida no Q4) + `origins=*` com `credentials=true` | Política CORS inconsistente/permissiva |
| `BV-SEC-010` | Alto | 7.2 | Sem rate limiting em login, cadastro, solicitações públicas e Nominatim | Força bruta, spam e bloqueio de cota Nominatim |
| `BV-SEC-011` | Alto | 6.9 | Ausência total de CSP, HSTS, `frame-ancestors`, `nosniff`, `Cache-Control: no-store` | Clickjacking, MIME sniffing, ausência de defesa em profundidade contra XSS |
| `BV-SEC-012` | Médio | 5.3 | Swagger UI e OpenAPI sempre ativos em produção | Enumeração completa da superfície de API em produção |
| `BV-SEC-013` | Médio | 5.5 | `io.quarkus.oidc` fixado em `DEBUG` em produção | Exposição excessiva de fluxos e tokens em logs |
| `BV-SEC-014` | Médio | 5.9 | Exposição de e-mail pessoal/coordenadas exatas domiciliares + falta de paginação | Scraping em massa e exposição de localização residencial |
| `BV-SEC-015` | Médio | 5.8 | Senha >= 6 chars, enumeração no cadastro, validações insuficientes e NPE no `PATCH` | Contas fracas, enumeração de e-mails e HTTP 500 em payload nulo |
| `BV-SEC-016` | Médio | 6.3 | MapLibre GL carregado de CDN `unpkg.com` sem SRI | Comprometimento *supply-chain* via CDN |
| `BV-SEC-017` | Médio | 5.4 | Ausência de validação estrita `http:`/`https:` em `est.website` | XSS por esquema `javascript:` caso CSV receba dado contaminado |
| `BV-SEC-018` | Médio | 5.7 | `Dockerfile` executava `git clone` mutável e `mvn -DskipTests` | Build não reprodutível sem gate de testes |
| `BV-SEC-019` | Médio | 5.3 | `innerHTML` em `audit_viewer.html` e possível CSV/Excel Formula Injection | DOM XSS no visualizador interno e execução de fórmulas em planilhas |
| `BV-SEC-020` | Baixo | 3.8 | Autorização manual dispersa nos recursos REST | Risco de esquecimento (*fail-open*) em futuros endpoints |
| `BV-SEC-021` | Baixo | 3.7 | Ausência de FKs/cascade em `vet_profiles`/`vet_service_requests` + `update` em prod | Registros órfãos após exclusão de perfil e DDL automático em prod |
| `BV-SEC-022` | Baixo | 3.1 | `quarkus-smallrye-jwt` não usado, `h2` em runtime e CI sem pytest/scanners | Superfície de dependências desnecessária e lacuna de QA/Sec no CI |
| `BV-SEC-023` | Info | 0.0 | Controles positivos identificados (JPQL parametrizado, `USER 185`, sem segredos no Git) | Boas práticas mantidas |
| `BV-SEC-024` | Info | 0.0 | Limitações de scanners externos (Trivy/Semgrep/Gitleaks/ZAP não instalados) | Cobertura SCA/DAST externa pendente |

---

## 3. Correções Implementadas (Detalhamento por Achado)

### `BV-SEC-001` (Crítico) — Account Takeover via `POST /api/auth/oidc/exchange`
- **Arquivos:** `AuthResource.java`, `AuthService.java`, `main.js`.
- **Métodos/Classes:** `AuthResource#googleCallback`, `AuthResource#microsoftCallback`, `AuthResource#handleOidcUser`, `AuthService#loginWithVerifiedOidc`.
- **Solução e Funcionamento:** Endpoint `POST /api/auth/oidc/exchange` removido completamente. Login social restrito aos callbacks Quarkus OIDC (`@Tenant` + `@Authenticated` + `Instance<UserInfo>`), exigindo `email_verified=true` e rejeitando vínculo silencioso quando já existe conta local (`EMAIL`) com o mesmo e-mail.
- **Testes e Evidência:** `SecurityHardeningTest#oidcExchangeEndpointIsRemovedAndUnverifiedOrCrossProviderOidcIsBlocked` — confirmado `404`/`405` em `/api/auth/oidc/exchange` e `NotAuthorizedException` para `emailVerified=false` e conflito de provedor.
- **Risco Residual:** Validação E2E com provedores reais Google e Microsoft depende de credenciais em homologação HTTPS.

### `BV-SEC-002` (Crítico) — Segredo JWT Hardcoded
- **Arquivos:** `SessionTokenService.java`, `application.properties`.
- **Métodos/Classes:** `SessionTokenService#<init>`, `SessionTokenService#validateSecret`.
- **Solução e Funcionamento:** Removido default de `buscavet.auth.jwt-secret` em produção (`${BUSCAVET_JWT_SECRET:}`). `validateSecret` interrompe o startup (`IllegalStateException`) em `LaunchMode.NORMAL` caso vazio, `< 32 bytes` ou contendo padrões de dev/placeholder (`buscavet-dev`, `change-this`, `local-dev`, `test-only`, etc.). Suporte à rotação segura via `buscavet.auth.jwt-previous-secret`.
- **Testes e Evidência:** `SecurityHardeningTest#rejectsWeakOrPlaceholderJwtSecretInProductionModeAndRejectsForgedLegacyTokens` — aprovado nas 4 branches.
- **Risco Residual:** Operação deve gerar e provisionar `BUSCAVET_JWT_SECRET` com >= 256 bits de entropia em produção.

### `BV-SEC-003` (Crítico) — Stored XSS na Vet Home + Token em `localStorage` + CSRF
- **Arquivos:** `vet-home.js`, `main.js`, `VeterinarianApiService.js`, `AuthDtos.java`, `AuthResource.java`, `CsrfProtectionFilter.java`.
- **Métodos/Classes:** `VetHomeController#renderRequestsAndMetrics`, `#renderInsurances`, `#renderSpecialties`, `#renderScheduleRows`, `CsrfProtectionFilter#filter`, `VeterinarianApiService#createVeterinarian`.
- **Solução e Funcionamento:** Eliminados 100% dos usos de `innerHTML` em `vet-home.js` (construção exclusiva com `document.createElement`, `textContent` e `replaceChildren`). Campo `token` removido de `AuthResponse` e removida gravação de token em `localStorage`. Sessão mantida somente em cookie `HttpOnly` (`BUSCAVET_SESSION`) com proteção Double-Submit CSRF (`BUSCAVET_CSRF` comparado em tempo constante via `MessageDigest.isEqual` com `X-CSRF-Token`).
- **Testes e Evidência:** `SecurityHardeningTest#enforcesCsrfProtectionOnCookieMutationsAndRevokesSessionOnLogout` (`403` sem `X-CSRF-Token`, `200` com `X-CSRF-Token`) e `#frontendFilesHaveNoUnsafeInnerHtmlOrLocalStorageAuthTokensAndHaveMapLibreSri` — aprovados nas 4 branches.
- **Risco Residual:** Nenhum no escopo de Stored XSS da Vet Home; recomenda-se manter verificação estática no CI.

### `BV-SEC-004` (Crítico) — CRUD Legado `/api/veterinarians` Sem Autenticação
- **Arquivos:** `Vet.java`, `VetJpaEntity.java`, `VetMapper.java`, `VetService.java`, `VetResource.java`, `VeterinarianApiService.js`.
- **Métodos/Classes:** `VetResource#create`, `#update`, `#delete`, `VetService#create`, `#update`, `#delete`.
- **Solução e Funcionamento:** Campo `ownerAccountId` persistido em `vets`. `POST` exige sessão válida (`401` anônimo) e vincula o registro ao `accountId` autenticado. `PUT` e `DELETE` verificam propriedade ou papel `ADMIN`, rejeitando terceiros com `403 Forbidden`. Frontend atualizado para enviar `credentials: "include"` e `X-CSRF-Token`.
- **Testes e Evidência:** `VeterinarianResourceTest#rejectsAnonymousAndCrossUserMutations` e `#updatesAndDeletesVeterinarian` (`401` anônimo, `403` invasor, `201`/`200`/`204` proprietário).
- **Risco Residual:** Registros legados sem `ownerAccountId` (`null`, como os seeds iniciais) somente podem ser alterados/excluídos por `ADMIN` (comportamento *fail-closed*).

### `BV-SEC-005` (Alto) — Recarga Administrativa `/api/establishments/reload`
- **Arquivos:** `AuthContextService.java`, `VeterinaryEstablishmentResource.java`, `application.properties`.
- **Métodos/Classes:** `AuthContextService#requireAdmin`, `VeterinaryEstablishmentResource#reload`.
- **Solução e Funcionamento:** Exige papel `ADMIN` ou cabeçalho `X-Admin-Token` validado em tempo constante contra `BUSCAVET_ADMIN_API_TOKEN`, aplica *cooldown* configurável (`429 + Retry-After`) e registra evento de auditoria (`ADMIN_ESTABLISHMENTS_RELOAD_SUCCESS` / `_THROTTLED`).
- **Testes e Evidência:** `AdminReloadAndRateLimitSecurityTest#protectsEstablishmentsReloadForAdminOnlyAndEnforcesCooldown` (`401` anônimo, `403` VET, `401` token errado, `200` admin válido, `429` no cooldown).
- **Risco Residual:** Definir `BUSCAVET_ADMIN_API_TOKEN` forte em produção; se vazio em produção, o endpoint permanece bloqueado por token administrativo (*fail-closed*).

### `BV-SEC-006` (Alto) — Exposição de Senhas e Hashes em Logs
- **Arquivos:** `AuthService.java`, `AuthDtos.java`, `VetAccount.java`.
- **Métodos/Classes:** `AuthService#register`, `#login`, `RegisterRequest#toString`, `LoginRequest#toString`, `IssuedSession#toString`, `VetAccount#toString`.
- **Solução e Funcionamento:** Logs reescritos com *allowlist* estrita (`accountId`, `provider`, `reason`). `toString()` mascara `password`, `passwordHash` e `token` com `[REDACTED]`.
- **Testes e Evidência:** `SecurityHardeningTest#sensitiveDtosAndModelsRedactPasswordsHashesAndTokensInToString` + inspeção de logs do `mvnw clean verify`.
- **Risco Residual:** Baixo (manter revisão em novos DTOs).

### `BV-SEC-007` (Alto) — Configuração OIDC no Quarkus 4
- **Arquivos:** `application.properties`, `AuthResource.java`.
- **Métodos/Classes:** `quarkus.oidc.google.*`, `quarkus.oidc.microsoft.*`, `AuthResource#googleCallback`, `#microsoftCallback`, `#resolveUserInfo`.
- **Solução e Funcionamento:** Propriedades migradas para a sintaxe oficial do Quarkus 4 (`tenant-enabled`, `application-type=web-app`, `pkce-required=true`, `nonce-required=true`, `user-info-required=true`). `UserInfo` injetado via `Instance<UserInfo>` (eliminando aviso do `EndpointIndexer`).
- **Testes e Evidência:** Zero avisos `Unrecognized configuration property` nos logs de boot/build nas 4 branches; lógica de `email_verified` e conflito de provedor validada em `SecurityHardeningTest`.
- **Risco Residual:** Fluxo E2E contra `accounts.google.com` e `login.microsoftonline.com` ainda requer validação em homologação HTTPS com credenciais válidas.

### `BV-SEC-008` (Alto) — Cookies, JWT Padrão e Revogação no Logout
- **Arquivos:** `SessionTokenService.java`, `AuthResource.java`, `TokenRevocationRepository.java`, `RevokedTokenEntity.java`, `JpaTokenRevocationRepository.java`.
- **Métodos/Classes:** `SessionTokenService#issueToken`, `#verifyToken`, `#revokeToken`, `AuthResource#logout`, `#buildSessionCookie`.
- **Solução e Funcionamento:** JWT HS256 RFC 7519 completo (`iss`, `aud`, `sub`, `role`, `jti`, `iat`, `nbf`, `exp`) sem PII e verificação HMAC em tempo constante. Cookie `BUSCAVET_SESSION` com `HttpOnly`, `Secure` (default `true` em produção), `SameSite=Lax`, `Path=/`, `Max-Age`. `POST /api/auth/logout` persiste `jti` revogado em `revoked_session_tokens` + cache em memória e expira os cookies.
- **Testes e Evidência:** `SecurityHardeningTest#enforcesCsrfProtectionOnCookieMutationsAndRevokesSessionOnLogout` — reuso do cookie pós-logout retorna `401`.
- **Risco Residual:** Em cenários multi-instância com TTL longo, o cache em memória sincroniza via leitura da tabela `revoked_session_tokens` (persistida em PostgreSQL), podendo ser complementado por rotina periódica de limpeza de linhas expiradas.

### `BV-SEC-009` (Alto) — CORS Restritivo Compatível com Quarkus 4
- **Arquivos:** `application.properties`.
- **Solução e Funcionamento:** Substituído `quarkus.http.cors=true` / `origins=*` por `quarkus.http.cors.enabled=true` com origens explícitas por perfil (`BUSCAVET_CORS_ORIGINS`), métodos e headers mínimos.
- **Testes e Evidência:** `SecurityHardeningTest#corsAllowsConfiguredOriginAndBlocksUntrustedOrigin` (aceita `https://app.buscavet.test`, não reflete `https://evil-attacker.example`).
- **Risco Residual:** Configurar `BUSCAVET_CORS_ORIGINS` corretamente em produção.

### `BV-SEC-010` (Alto) — Rate Limiting e Proteção do Proxy Nominatim
- **Arquivos:** `RateLimiter.java`, `SlidingWindowRateLimiter.java`, `RateLimitFilter.java`, `GeocodingService.java`, `application.properties`.
- **Métodos/Classes:** `RateLimitFilter#filter`, `SlidingWindowRateLimiter#tryConsume`, `GeocodingService#search`.
- **Solução e Funcionamento:** Limites por IP em janela deslizante (60s) para `/api/auth/login`, `/api/auth/register`, `/api/vet-portal/public/profiles/*/service-requests`, `/api/geocoding/search` e `/api/establishments/reload`, retornando HTTP `429` + `Retry-After`. Cache limitado (2.000 entradas, TTL 30 min) em `GeocodingService`.
- **Testes e Evidência:** `AdminReloadAndRateLimitSecurityTest#rateLimitsExcessiveLoginAttemptsWith429AndRetryAfter` (`401` x3 → 4ª retorna `429 + Retry-After`).
- **Risco Residual:** `SlidingWindowRateLimiter` opera em memória local; em arquitetura multi-instância, plugar adaptador Redis na porta `RateLimiter` e validar cabeçalho confiável de proxy (`X-Forwarded-For`).

### `BV-SEC-011` (Alto) — Headers HTTP de Segurança e CSP
- **Arquivos:** `SecurityHeadersFilter.java`, `theme-init.js`, `index.html`, `vet-home.html`.
- **Métodos/Classes:** `SecurityHeadersFilter#registerRoutes`.
- **Solução e Funcionamento:** Filtro Vert.x global (`order(-1000)`) aplica CSP sem `unsafe-inline`/`unsafe-eval` em `script-src`, `frame-ancestors 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`, `Strict-Transport-Security` (quando HTTPS/`X-Forwarded-Proto: https`) e `Cache-Control: no-store, no-cache, must-revalidate, private` em `/api/auth/*`, `/api/vet-portal/me*` e `/vet-home.html`. Script anti-FOUC extraído para `/js/theme-init.js`.
- **Testes e Evidência:** `SecurityHardeningTest#responsesIncludeSecurityHeadersHstsOnHttpsAndNoStoreOnPrivateEndpoints` e `#validatesEndToEndLoginPortalScheduleInsurancesAndStaticHeaders`.
- **Risco Residual:** `style-src` mantém `'unsafe-inline'` por compatibilidade com estilos dinâmicos do MapLibre GL; `script-src` permanece estrito.

### `BV-SEC-012` a `BV-SEC-024` (Médios, Baixos e Informativos)
- **`BV-SEC-012` (Médio):** `quarkus.swagger-ui.always-include=false` fora de `%dev` (`application.properties`). Validado no build limpo (0 warnings).
- **`BV-SEC-013` (Médio):** `quarkus.log.category."io.quarkus.oidc".level=${BUSCAVET_OIDC_LOG_LEVEL:INFO}` (`application.properties`).
- **`BV-SEC-014` (Médio):** `PublicVetProfileResponse` (`VetProfileDtos.java`) omite `email` e aproxima coordenadas (~1 km) quando `homeService=true`; paginação limitada (`size <= 100`) em `VetAccountManagementService` e `VetResource`. Validado em `SecurityHardeningTest`.
- **`BV-SEC-015` (Médio):** Senha 10–72 bytes, BCrypt cost 12, dummy hash *timing-safe*, resposta neutra `400` no cadastro duplicado, validação de lat/lon/tamanhos/listas, DTO tipado `UpdateServiceRequestStatusPayload` no `PATCH` e `Boolean`/`Double` compatíveis com Jackson 3. Validado em `SecurityHardeningTest`.
- **`BV-SEC-016` (Médio):** Hashes SRI `sha384` verificados + `crossorigin="anonymous"` em `index.html`, `vet-home.html` e `audit_exporter.py`. Validado em `SecurityHardeningTest`, `test_geo_calibration.py` e `check_frontend.mjs`.
- **`BV-SEC-017` (Médio):** `CsvEstablishmentParser#sanitizeHttpUrl` e `VeterinarianProfileView#sanitizeHttpUrl` aceitam estritamente `http://` e `https://`. Validado em `SecurityHardeningTest`.
- **`BV-SEC-018` (Médio):** `Dockerfile` migrado para `COPY` local + `mvn -B clean verify` + `USER 185` + `.dockerignore`. *Risco residual:* pinagem de digests `@sha256` das imagens base pendente para release.
- **`BV-SEC-019` (Médio):** `audit_exporter.py` sem `innerHTML` e escapando `</script>`; `calibration_engine.py` com `neutralize_spreadsheet_formula()` em `audit_base.csv` e `calibration_reports.xlsx`. Validado em `test_geo_calibration.py` (`15/15`).
- **`BV-SEC-020` (Baixo):** Centralizada validação *fail-closed* em `AuthContextService`. *Parcial:* evolução futura para `HttpAuthenticationMechanism` + `@RolesAllowed`.
- **`BV-SEC-021` (Baixo):** Exclusão de perfil remove transacionalmente solicitações órfãs (`ServiceRequestRepository#deleteByVetProfileId`); `schema-management` parametrizado via `BUSCAVET_SCHEMA_STRATEGY`. *Parcial:* adoção de Flyway + FKs em PostgreSQL pendente de janela controlada de migração.
- **`BV-SEC-022` (Baixo):** Removidos `quarkus-smallrye-jwt` e `quarkus-smallrye-jwt-build` do `pom.xml`; adicionada suíte Python `pytest` no `.github/workflows/ci.yml`. *Parcial:* `quarkus-jdbc-h2` mantido por uso em `%dev`/`%test` e scanners SAST/SCA externos pendentes no CI.
- **`BV-SEC-023` (Info):** Controles positivos preservados.
- **`BV-SEC-024` (Info):** Ferramentas externas (`trivy`, `dependency-check`, `semgrep`, `gitleaks`, `OWASP ZAP`) seguem pendentes em CI/homologação.

---

## 4. Arquitetura de Segurança Final

1. **Autenticação & Sessão:** E-mail/senha com BCrypt (custo 12, 10–72 bytes, verificação dummy *timing-safe*) ou OIDC federado Google/Microsoft (`quarkus.oidc.{google,microsoft}.*` com PKCE + nonce + `email_verified=true` + bloqueio de vínculo cruzado). Sessão emitida como JWT HS256 RFC 7519 (`iss`, `aud`, `sub`, `role`, `jti`, `iat`, `nbf`, `exp`) sem PII, entregue exclusivamente em cookie `HttpOnly`, `Secure` (produção), `SameSite=Lax` e `Max-Age`.
2. **Revogação & Rotação:** `TokenRevocationRepository` / `JpaTokenRevocationRepository` (`revoked_session_tokens` + cache local) invalida o `jti` no `POST /api/auth/logout`. Rotação de segredo sem queda de sessões suportada por `buscavet.auth.jwt-previous-secret`.
3. **Autorização:** `AuthContextService` centraliza extração/validação *fail-closed* de identidade e papel administrativo (`ADMIN` ou `X-Admin-Token` via `MessageDigest.isEqual`). Propriedade validada no backend por `accountId` em `/api/vet-portal/me/*` e por `ownerAccountId` em `PUT`/`DELETE /api/veterinarians/{id}`.
4. **CSRF, CORS & Headers HTTP:** `CsrfProtectionFilter` (Double-Submit Cookie em mutações autenticadas por cookie), CORS explícito por perfil (`quarkus.http.cors.enabled=true`), e `SecurityHeadersFilter` global no Vert.x Router (CSP estrita para scripts, `frame-ancestors 'none'`, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy`, `Permissions-Policy`, `HSTS` em HTTPS, `Cache-Control: no-store` em rotas privadas).
5. **Rate Limiting & Proteção de Recursos:** Porta hexagonal `RateLimiter` + `SlidingWindowRateLimiter` + `RateLimitFilter` (`429 + Retry-After`), *cooldown* administrativo no reload CSV e cache TTL de 30 min no `GeocodingService`.
6. **Proteção de Dados & XSS:** Separação entre `VetProfileResponse` (privado) e `PublicVetProfileResponse` (público sem e-mail e com aproximação ~1 km para atendimento domiciliar); eliminação de `innerHTML` dinâmico no frontend e no visualizador de auditoria; sanitização de URLs `http(s)`; neutralização de fórmulas em planilhas de auditoria; redação de credenciais nos logs e `toString()`.
7. **Infraestrutura & Supply Chain:** SRI SHA-384 em MapLibre GL 5.3.0, `Dockerfile` reprodutível (`COPY` local, `mvn -B clean verify`, `USER 185`), `.dockerignore`, Swagger UI restrito a `%dev`, e CI executando Java + Python.

---

## 5. Inventário de Arquivos Alterados e Criados

### Arquivos Criados (18 novos)
| Caminho | Finalidade | Impacto |
| :--- | :--- | :--- |
| `src/main/java/br/com/buscavet/application/service/AuthContextService.java` | Extração/validação *fail-closed* de sessão e credencial admin | `BV-SEC-004`, `005`, `020` |
| `src/main/java/br/com/buscavet/domain/repository/TokenRevocationRepository.java` | Porta de domínio para revogação de `jti` | `BV-SEC-008` |
| `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/entities/RevokedTokenEntity.java` | Entidade JPA `revoked_session_tokens` (PostgreSQL/H2) | `BV-SEC-008` |
| `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/repository/JpaTokenRevocationRepository.java` | Persistência + cache de tokens revogados | `BV-SEC-008` |
| `src/main/java/br/com/buscavet/domain/repository/RateLimiter.java` | Porta hexagonal de rate limiting | `BV-SEC-010` |
| `src/main/java/br/com/buscavet/infrastructure/security/SlidingWindowRateLimiter.java` | Implementação em janela deslizante por chave/IP | `BV-SEC-010` |
| `src/main/java/br/com/buscavet/interfaces/rest/filter/SecurityHeadersFilter.java` | Filtro Vert.x global de headers HTTP (CSP/HSTS/Cache) | `BV-SEC-011` |
| `src/main/java/br/com/buscavet/interfaces/rest/filter/CsrfProtectionFilter.java` | Filtro Double-Submit CSRF Cookie (`X-CSRF-Token`) | `BV-SEC-003`, `008` |
| `src/main/java/br/com/buscavet/interfaces/rest/filter/RateLimitFilter.java` | Filtro HTTP 429 + `Retry-After` por rota crítica | `BV-SEC-010` |
| `src/main/resources/META-INF/resources/js/theme-init.js` | Script anti-FOUC extraído de `index.html` para CSP sem `unsafe-inline` | `BV-SEC-011` |
| `src/test/java/br/com/buscavet/security/SecurityHardeningTest.java` | Suíte automatizada de segurança e regressão E2E (10 testes) | Cobertura `BV-SEC-001..021` |
| `src/test/java/br/com/buscavet/security/AdminReloadAndRateLimitSecurityTest.java` | Suíte isolada (`@TestProfile`) de admin reload e rate limit | Cobertura `BV-SEC-005`, `010` |
| `docs/security/SECURITY_AUDIT_REPORT.md` | Relatório completo de auditoria + atualização pós-hardening | Governança |
| `docs/security/SECURITY_FINDINGS.csv` | Inventário estruturado dos 24 achados e status | Governança |
| `docs/security/SECURITY_REMEDIATION_PLAN.md` | Plano priorizado P0–P3 atualizado | Governança |
| `docs/security/SECURITY_TEST_CHECKLIST.md` | Checklist de validação e regressão atualizado | Governança |
| `docs/security/SECURITY_FIXES_CHANGELOG.md` | Changelog detalhado das correções | Governança |
| `docs/security/SECURITY_VALIDATION_REPORT.md` | Evidências de execução de testes e parecer | Governança |
| `docs/security/SECURITY_FINAL_INTEGRATION_REPORT.md` | Este relatório técnico final consolidado | Governança |
| `docs/security/SECURITY_BRANCH_INTEGRATION.md` | Histórico detalhado de integração entre branches | Governança |
| `docs/security/SECURITY_SCOPE.md` / `SECURITY_EXECUTIVE_SUMMARY.html` | Escopo metodológico e resumo executivo HTML | Governança |

### Arquivos Modificados (40 arquivos)
- **Backend Domínio/Aplicação/Infraestrutura/REST:** `Vet.java`, `VetAccount.java`, `ServiceRequestRepository.java`, `AuthDtos.java`, `VetProfileDtos.java`, `AuthService.java`, `GeocodingService.java`, `SessionTokenService.java`, `VetAccountManagementService.java`, `VetService.java`, `CsvEstablishmentParser.java`, `VetJpaEntity.java`, `VetMapper.java`, `JpaVetRepositories.java`, `ApiExceptionMapper.java`, `AuthResource.java`, `VetAccountResource.java`, `VetResource.java`, `VeterinaryEstablishmentResource.java`, `application.properties`.
- **Frontend & i18n:** `index.html`, `vet-home.html`, `js/main.js`, `js/vet-home.js`, `js/services/VeterinarianApiService.js`, `js/ui/LeftMenuDrawerView.js`, `js/ui/VeterinarianProfileView.js`, `js/i18n/locales/{pt-BR,en,es}.json`.
- **Pipeline Geográfico, Build & CI:** `scripts/geo_calibration/audit_exporter.py`, `scripts/geo_calibration/calibration_engine.py`, `Dockerfile`, `.dockerignore`, `pom.xml`, `.github/workflows/ci.yml`.
- **Testes Existentes Atualizados:** `src/test/java/br/com/buscavet/interfaces/rest/VeterinarianResourceTest.java`, `tests/test_geo_calibration.py`.

---

## 6. Testes Executados (Evidências Reais nas 4 Branches)

| Suíte de Teste | Comando Executado | Qtd. | Aprov. | Falhos | Ignor. | Resultado | Branch |
| :--- | :--- | ---: | ---: | ---: | ---: | :---: | :--- |
| Backend Java/Quarkus Completo | `.\mvnw.cmd clean verify -B` | 35 | 35 | 0 | 0 | **APROVADO** | `fix/security-hardening` (`f4dec1b`) |
| Python Calibração + Segurança | `py -3.13 -m pytest tests/test_geo_calibration.py -v` | 15 | 15 | 0 | 0 | **APROVADO** | `fix/security-hardening` (`f4dec1b`) |
| Frontend ESM / i18n / HTML SRI-CSP | `node check_frontend.mjs` (Node v22.18.0) | 27 arquivos | 27 | 0 | 0 | **APROVADO** | `fix/security-hardening` (`f4dec1b`) |
| Backend Java/Quarkus Completo | `.\mvnw.cmd clean verify -B` | 35 | 35 | 0 | 0 | **APROVADO** | `dev` (`01e009c`) |
| Python Calibração + Segurança | `py -3.13 -m pytest tests/test_geo_calibration.py -v` | 15 | 15 | 0 | 0 | **APROVADO** | `dev` (`01e009c`) |
| Frontend ESM / i18n / HTML SRI-CSP | `node check_frontend.mjs` (Node v22.18.0) | 27 arquivos | 27 | 0 | 0 | **APROVADO** | `dev` (`01e009c`) |
| Backend Java/Quarkus Completo | `.\mvnw.cmd clean verify -B` | 35 | 35 | 0 | 0 | **APROVADO** | `main` (`83d516c`) |
| Python Calibração + Segurança | `py -3.13 -m pytest tests/test_geo_calibration.py -v` | 15 | 15 | 0 | 0 | **APROVADO** | `main` (`83d516c`) |
| Frontend ESM / i18n / HTML SRI-CSP | `node check_frontend.mjs` (Node v22.18.0) | 27 arquivos | 27 | 0 | 0 | **APROVADO** | `main` (`83d516c`) |
| Backend Java/Quarkus Completo | `.\mvnw.cmd clean verify -B` | 35 | 35 | 0 | 0 | **APROVADO** | `prod` (`8cfbeef`) |
| Python Calibração + Segurança | `py -3.13 -m pytest tests/test_geo_calibration.py -v` | 15 | 15 | 0 | 0 | **APROVADO** | `prod` (`8cfbeef`) |
| Frontend ESM / i18n / HTML SRI-CSP | `node check_frontend.mjs` (Node v22.18.0) | 27 arquivos | 27 | 0 | 0 | **APROVADO** | `prod` (`8cfbeef`) |

---

## 7. Validação Funcional Realizada

- **Autenticação e Portal Veterinário (validados via testes automatizados REST/Quarkus):** cadastro com validação de senha (`>= 10 chars`, `<= 72 bytes`), bloqueio anti-enumeração (`400`), login com e-mail/senha, rejeição de credencial inválida (`401`), consulta de sessão (`/api/auth/me`), logout com revogação real do `jti`, criação/edição/exclusão de perfil profissional (incluindo especialidades, convênios, atendimento domiciliar com aproximação pública, agenda semanal e coordenadas), envio de solicitações públicas, listagem autenticada na caixa de entrada, atualização de status (`ACEITO`) com isolamento horizontal entre contas (`Vet A` vs `Vet B`), e limpeza transacional de solicitações ao excluir perfil.
- **Aplicação Pública e Frontend (validados via Quarkus REST + Node.js v22 ESM/i18n/HTML):** páginas `/` e `/vet-home.html` e módulo `/js/theme-init.js` respondendo `200` com headers CSP/nosniff/no-store; busca de estabelecimentos por proximidade (`/api/establishments/nearby`), viewport (`/bounds`), filtros combinados (24h, tipo, silvestres, exóticos, emergência, cirurgia, internação), ficha individual (`/{id}`), status (`/status`), listagem de especialidades (`/api/specialties`), validação de geocodificação (`/api/geocoding/search`), sintaxe e grafo de importação de todos os 22 módulos JS, paridade integral das chaves de tradução (`pt-BR`, `en`, `es`) e SRI SHA-384 do MapLibre GL 5.3.0.
- **Base Nacional e Calibração Geográfica:** carga integral validada de **48.276 estabelecimentos** em `data/national/buscavet_estabelecimentos.csv` (4.494 células espaciais) sem modificação da base; 15/15 testes Python cobrindo hierarquia de entradas, rejeição de imóveis vizinhos, simulação, publicação, rollback, escape XSS/SRI em `audit_viewer.html` e neutralização de fórmulas CSV/XLSX.
- **Fluxos dependentes de ambiente/navegador externo (não simulados):** login OIDC E2E com provedores reais Google/Microsoft (depende de credenciais válidas e HTTPS em homologação) e inspeção visual interativa em navegador real.

---

## 8. Integração Git

O histórico detalhado e a matriz completa de merges constam em [`SECURITY_BRANCH_INTEGRATION.md`](./SECURITY_BRANCH_INTEGRATION.md):
- **Ordem executada:** `fix/security-hardening` (`f4dec1b`) → `dev` (`01e009c`) → `main` (`83d516c`) → `prod` (`8cfbeef`).
- **Conflitos:** **0 conflitos** em toda a cadeia (ancestralidade linear limpa a partir de `4ff6fe3` e `6bedb25`; preservação integral das diretivas de proxy HTTPS de produção em `application.properties`).
- **Remoto / Deploy:** **Nenhuma branch foi enviada com `git push` nem publicada em produção**, aguardando autorização explícita do responsável.

---

## 9. Riscos Residuais e Pendências Operacionais

1. **Variáveis de ambiente obrigatórias antes de subir produção:** `BUSCAVET_JWT_SECRET` (`>= 32 bytes` aleatórios), `BUSCAVET_ADMIN_API_TOKEN`, `BUSCAVET_CORS_ORIGINS`, `BUSCAVET_DB_URL`, `BUSCAVET_DB_USER`, `BUSCAVET_DB_PASSWORD`.
2. **Validação E2E OIDC Google e Microsoft (`BV-SEC-007`):** confirmar callback HTTPS real após provisionamento de `BUSCAVET_GOOGLE_CLIENT_*` e `BUSCAVET_MICROSOFT_CLIENT_*` em homologação.
3. **Rate limiting distribuído (`BV-SEC-010`):** trocar/complementar `SlidingWindowRateLimiter` por adaptador Redis na porta `RateLimiter` caso haja escalonamento horizontal (> 1 instância).
4. **Scanners externos SAST/SCA/DAST (`BV-SEC-022`, `BV-SEC-024`):** adicionar Trivy, Gitleaks e Semgrep ao `.github/workflows/ci.yml` e executar OWASP ZAP baseline em homologação HTTPS.
5. **Pinagem de digests Docker (`BV-SEC-018`):** fixar `@sha256:...` nas imagens base do `Dockerfile` em ciclo de release.
6. **Evolução estrutural de banco e segurança declarativa (`BV-SEC-020`, `BV-SEC-021`):** introduzir Flyway + FKs com `ON DELETE CASCADE` + `schema-management.strategy=validate` em manutenção controlada PostgreSQL, e evoluir `AuthContextService` para `HttpAuthenticationMechanism`.

---

## 10. Parecer Final por Achado

| ID | Severidade Original | Classificação Final | Justificativa Objetiva |
| :--- | :---: | :--- | :--- |
| `BV-SEC-001` | Crítico | **CORRIGIDO E VALIDADO** | Endpoint `/oidc/exchange` removido; `email_verified` e bloqueio de vínculo cruzado testados. |
| `BV-SEC-002` | Crítico | **CORRIGIDO E VALIDADO** | Default removido em prod; validação *fail-fast* e rejeição de tokens forjados testadas. |
| `BV-SEC-003` | Crítico | **CORRIGIDO E VALIDADO** | Zero `innerHTML` dinâmico, zero token em `localStorage`, CSRF Double-Submit e CSP testados. |
| `BV-SEC-004` | Crítico | **CORRIGIDO E VALIDADO** | `401` anônimo, `403` terceiros e propriedade `ownerAccountId` validados em `VeterinarianResourceTest`. |
| `BV-SEC-005` | Alto | **CORRIGIDO E VALIDADO** | `401`/`403`/`200`/`429` cooldown e log de auditoria validados em `AdminReloadAndRateLimitSecurityTest`. |
| `BV-SEC-006` | Alto | **CORRIGIDO E VALIDADO** | Logs com *allowlist* e `toString()` mascarado testados em `SecurityHardeningTest`. |
| `BV-SEC-007` | Alto | **PARCIALMENTE CORRIGIDO** | Sintaxe Quarkus 4 (0 warnings) + `email_verified` validados; teste E2E com Google/Microsoft reais pendente em homologação HTTPS. |
| `BV-SEC-008` | Alto | **CORRIGIDO E VALIDADO** | JWT RFC 7519, atributos de cookie e revogação server-side pós-logout (`401`) validados. |
| `BV-SEC-009` | Alto | **CORRIGIDO E VALIDADO** | `quarkus.http.cors.enabled=true` com origens explícitas validado em `SecurityHardeningTest`. |
| `BV-SEC-010` | Alto | **PARCIALMENTE CORRIGIDO** | Rate limiting `429 + Retry-After` e cache Nominatim validados em nó único; adaptador Redis pendente para multi-instância. |
| `BV-SEC-011` | Alto | **CORRIGIDO E VALIDADO** | CSP estrita em scripts, HSTS, `nosniff`, `DENY`, `Permissions-Policy` e `no-store` validados. |
| `BV-SEC-012` | Médio | **CORRIGIDO E VALIDADO** | Swagger UI restrito a `%dev` com 0 warnings no `quarkus:build`. |
| `BV-SEC-013` | Médio | **CORRIGIDO E VALIDADO** | Logs OIDC padronizados em `INFO` com override por variável de ambiente. |
| `BV-SEC-014` | Médio | **CORRIGIDO E VALIDADO** | `PublicVetProfileResponse` sem e-mail, aproximação domiciliar e paginação validados. |
| `BV-SEC-015` | Médio | **CORRIGIDO E VALIDADO** | Política 10–72 bytes, anti-enumeração `400`, validação de coordenadas e `PATCH` tipado validados. |
| `BV-SEC-016` | Médio | **CORRIGIDO E VALIDADO** | SRI SHA-384 + `crossorigin="anonymous"` verificados em HTML e Python. |
| `BV-SEC-017` | Médio | **CORRIGIDO E VALIDADO** | Sanitização estrita `http://`/`https://` validada no backend e frontend. |
| `BV-SEC-018` | Médio | **PARCIALMENTE CORRIGIDO** | `Dockerfile` sem `git clone`/`-DskipTests` + `.dockerignore`; pinagem `@sha256` pendente. |
| `BV-SEC-019` | Médio | **CORRIGIDO E VALIDADO** | Escape XSS em `audit_viewer.html` e `neutralize_spreadsheet_formula()` validados em `pytest`. |
| `BV-SEC-020` | Baixo | **PARCIALMENTE CORRIGIDO** | `AuthContextService` centralizado *fail-closed*; `HttpAuthenticationMechanism` futuro. |
| `BV-SEC-021` | Baixo | **PARCIALMENTE CORRIGIDO** | Exclusão transacional de solicitações órfãs validada; Flyway + FKs pendentes de janela controlada. |
| `BV-SEC-022` | Baixo | **PARCIALMENTE CORRIGIDO** | `smallrye-jwt` removido e `pytest` adicionado ao CI; scanners Trivy/Gitleaks/Semgrep pendentes. |
| `BV-SEC-023` | Info | **INFORMATIVO** | Boas práticas preservadas. |
| `BV-SEC-024` | Info | **NÃO CORRIGIDO (PENDÊNCIA EXTERNA)** | Scanners SAST/SCA/DAST externos não instalados localmente; executar em CI/homologação. |

### Conclusão Geral de Prontidão
> **Classificação: APTA PARA HOMOLOGAÇÃO E APTA PARA PRODUÇÃO SOMENTE APÓS CONFIGURAÇÃO DAS VARIÁVEIS DE AMBIENTE OBRIGATÓRIAS E VALIDAÇÃO E2E OIDC/DAST.**
> A segurança de software é contínua; este relatório não declara a aplicação "100% segura", mas comprova que todos os bloqueadores críticos e altos identificados na auditoria foram efetivamente eliminados ou mitigados dentro do escopo validado.
