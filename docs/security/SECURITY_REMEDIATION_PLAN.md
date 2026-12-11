# Plano de Correção Priorizado — BuscaVet (Pós-Hardening)

Este documento acompanha a execução da remediação dos 22 achados acionáveis da auditoria (`commit 6bedb25`) na cadeia **`fix/security-hardening` → `dev` → `main` → `prod`** (ver relatório consolidado em [`SECURITY_FINAL_INTEGRATION_REPORT.md`](./SECURITY_FINAL_INTEGRATION_REPORT.md) e histórico de merges em [`SECURITY_BRANCH_INTEGRATION.md`](./SECURITY_BRANCH_INTEGRATION.md)).

**Resumo de execução:**
- **P0 (Críticos / Bloqueadores):** `6/6` **Corrigidos e validados** (`BV-SEC-001` a `BV-SEC-006`)
- **P1 (Alta Prioridade):** `5/5` **Corrigidos e validados** (`BV-SEC-007` a `BV-SEC-011`, com nota de backend distribuído para multi-instância em `BV-SEC-010`)
- **P2 (Hardening):** `8/8` **Corrigidos/Mitigados e validados** (`BV-SEC-012` a `BV-SEC-019`)
- **P3 (Governança / Preventivo):** `3/3` **Parcialmente mitigados sem migrações destrutivas** (`BV-SEC-020` a `BV-SEC-022`; `BV-SEC-024` pendente de ambiente de homologação/ferramentas externas)

---

## P0 — Correção Imediata (Bloqueadores de Produção) — CONCLUÍDA

| Ordem | Achado | Status | Ação Implementada | Validação |
| :---: | :--- | :---: | :--- | :--- |
| 1 | **`BV-SEC-001`** | **Corrigido** | Removido `POST /api/auth/oidc/exchange`; OIDC exige callback validado pelo Quarkus, `email_verified=true` e bloqueia vínculo silencioso entre provedores. | `SecurityHardeningTest#oidcExchangeEndpointIsRemovedAndUnverifiedOrCrossProviderOidcIsBlocked` |
| 2 | **`BV-SEC-002`** | **Corrigido** | Removido fallback hardcoded de `buscavet.auth.jwt-secret` em produção; validação fail-fast (`>= 32 bytes`, rejeita defaults/placeholders em `LaunchMode.NORMAL`) + suporte a rotação via `buscavet.auth.jwt-previous-secret`. | `SecurityHardeningTest#rejectsWeakOrPlaceholderJwtSecretInProductionModeAndRejectsForgedLegacyTokens` |
| 3 | **`BV-SEC-003`** | **Corrigido** | Eliminado `innerHTML` em `vet-home.js` (DOM APIs + `textContent`); removido `token` da resposta JSON e do `localStorage`; sessão exclusivamente em cookie `HttpOnly` + double-submit CSRF (`BUSCAVET_CSRF` / `X-CSRF-Token`). | `SecurityHardeningTest#enforcesCsrfProtectionOnCookieMutationsAndRevokesSessionOnLogout` e `#frontendFilesHaveNoUnsafeInnerHtmlOrLocalStorageAuthTokensAndHaveMapLibreSri` |
| 4 | **`BV-SEC-004`** | **Corrigido** | `POST /api/veterinarians` exige autenticação e registra `ownerAccountId`; `PUT` e `DELETE` exigem propriedade ou papel `ADMIN` (`401` anônimo, `403` terceiros). | `VeterinarianResourceTest#rejectsAnonymousAndCrossUserMutations` e `#updatesAndDeletesVeterinarian` |
| 5 | **`BV-SEC-005`** | **Corrigido** | `POST /api/establishments/reload` protegido via `AuthContextService#requireAdmin` (`ADMIN` ou `X-Admin-Token` em tempo constante), cooldown (`429 + Retry-After`) e auditoria em log. | `AdminReloadAndRateLimitSecurityTest#protectsEstablishmentsReloadForAdminOnlyAndEnforcesCooldown` |
| 6 | **`BV-SEC-006`** | **Corrigido** | Removidos objetos sensíveis dos logs (`AuthService`); sobrescrito `toString()` com `[REDACTED]` em `RegisterRequest`, `LoginRequest`, `IssuedSession` e `VetAccount`. | `SecurityHardeningTest#sensitiveDtosAndModelsRedactPasswordsHashesAndTokensInToString` |

---

## P1 — Alta Prioridade (Pré-Lançamento) — CONCLUÍDA

| Ordem | Achado | Status | Ação Implementada | Pendência / Nota |
| :---: | :--- | :---: | :--- | :--- |
| 7 | **`BV-SEC-007`** | **Corrigido** | Propriedades OIDC migradas para `quarkus.oidc.google.*` e `quarkus.oidc.microsoft.*` com `tenant-enabled`, `pkce-required=true`, `nonce-required=true`; `UserInfo` via CDI; exigido `email_verified=true`. | Validar fluxo E2E com credenciais reais Google/Microsoft em homologação HTTPS. |
| 8 | **`BV-SEC-008`** | **Corrigido** | Token migrado para JWT HS256 RFC 7519 (`iss`, `aud`, `sub`, `role`, `jti`, `iat`, `nbf`, `exp`) sem PII; cookie `HttpOnly`, `Secure` em produção, `SameSite=Lax`, `Max-Age`; logout revoga `jti` na tabela `revoked_session_tokens`. | Executar rotação planejada de `BUSCAVET_JWT_SECRET` ao subir em produção. |
| 9 | **`BV-SEC-009`** | **Corrigido** | Corrigido para `quarkus.http.cors.enabled=true` com origens explícitas por perfil (`BUSCAVET_CORS_ORIGINS`), sem `*` com credenciais. | Definir `BUSCAVET_CORS_ORIGINS` com o(s) domínio(s) HTTPS oficiais em produção. |
| 10 | **`BV-SEC-010`** | **Corrigido (Single-node)** | `RateLimitFilter` + porta hexagonal `RateLimiter` (`SlidingWindowRateLimiter`) limitando `/api/auth/login`, `/api/auth/register`, `/service-requests`, `/api/geocoding/search` e `/api/establishments/reload` (`429 + Retry-After`) + cache TTL 30 min em `GeocodingService`. | Se houver escalonamento horizontal (>1 réplica), acoplar adaptador Redis à porta `RateLimiter`. |
| 11 | **`BV-SEC-011`** | **Corrigido** | `SecurityHeadersFilter` global (Vert.x Router) injeta CSP sem `unsafe-inline` em `script-src`, `frame-ancestors 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`, `HSTS` em HTTPS e `Cache-Control: no-store` em rotas privadas. | Script inline extraído para `/js/theme-init.js`. |

---

## P2 — Prioridade Intermediária (Hardening) — CONCLUÍDA

| Ordem | Achado | Status | Ação Implementada | Pendência / Nota |
| :---: | :--- | :---: | :--- | :--- |
| 12 | **`BV-SEC-012`** | **Corrigido** | `quarkus.swagger-ui.always-include=false` (habilitado apenas em `%dev`). | — |
| 13 | **`BV-SEC-013`** | **Corrigido** | `quarkus.log.category."io.quarkus.oidc".level=${BUSCAVET_OIDC_LOG_LEVEL:INFO}`. | — |
| 14 | **`BV-SEC-014`** | **Corrigido** | Criado `PublicVetProfileResponse` (sem e-mail privado; aproxima coordenadas ~1 km para `homeService=true`); paginação limitada (`size <= 100`) em `/public/profiles` e `/veterinarians`. | — |
| 15 | **`BV-SEC-015`** | **Corrigido** | Senha 10–72 bytes, BCrypt cost 12, dummy hash timing-safe no login, resposta neutra anti-enumeração, validação completa de perfil/coordenadas/listas e DTO tipado `UpdateServiceRequestStatusPayload` no `PATCH`. | Fluxo de verificação de e-mail por link transacional permanece opcional para fase seguinte. |
| 16 | **`BV-SEC-016`** | **Corrigido** | Hashes SRI SHA-384 verificados e `crossorigin="anonymous"` em `index.html`, `vet-home.html` e `audit_exporter.py`. | — |
| 17 | **`BV-SEC-017`** | **Corrigido** | Sanitização estrita `http://`/`https://` em `CsvEstablishmentParser#sanitizeHttpUrl` e `VeterinarianProfileView#sanitizeHttpUrl`. | — |
| 18 | **`BV-SEC-018`** | **Mitigado** | `Dockerfile` refatorado (`COPY` local, sem `git clone`, sem `-DskipTests`, `mvn -B clean verify`, `USER 185`) + criado `.dockerignore`. | Pinar digests `@sha256:...` das imagens base no pipeline de release. |
| 19 | **`BV-SEC-019`** | **Corrigido** | Eliminado `innerHTML` e escapado `</script>` em `audit_exporter.py`; criada `neutralize_spreadsheet_formula()` em `calibration_engine.py` para `audit_base.csv` e `calibration_reports.xlsx`. | Base ativa `data/national/buscavet_estabelecimentos.csv` preservada intacta. |

---

## P3 — Melhorias Preventivas e Governança — PARCIAL / ROADMAP

| Ordem | Achado | Status | Ação Implementada | Pendência |
| :---: | :--- | :---: | :--- | :--- |
| 20 | **`BV-SEC-020`** | **Mitigado** | Centralizada extração e validação fail-closed em `AuthContextService`. | Migração futura para `HttpAuthenticationMechanism` + `@RolesAllowed` declarativos. |
| 21 | **`BV-SEC-021`** | **Mitigado** | Exclusão de perfil remove transacionalmente solicitações órfãs (`deleteByVetProfileId`); `schema-management.strategy` parametrizado via `BUSCAVET_SCHEMA_STRATEGY`. | Introduzir Flyway + FKs com `ON DELETE CASCADE` em janela controlada de migração de banco (não executada nesta etapa por restrição de não-destrutividade). |
| 22 | **`BV-SEC-022`** | **Mitigado** | Removidos `quarkus-smallrye-jwt` e `quarkus-smallrye-jwt-build` não utilizados do `pom.xml`; adicionada suíte Python `pytest` no `.github/workflows/ci.yml`. | Adicionar jobs de Trivy, Gitleaks e Semgrep no GitHub Actions; `quarkus-jdbc-h2` mantido por uso em `%dev` e `%test`. |
| 23 | **`BV-SEC-024`** | **Pendente** | Inventário de dependências runtime verificado a partir do artefato empacotado. | Executar OWASP ZAP baseline, Trivy e Semgrep em homologação HTTPS. |
