# Changelog de Correções de Segurança — BuscaVet (`fix/security-hardening`)

- **Branch base original:** `main` (`6bedb25`) / `dev` e `prod` (`4ff6fe3`)
- **Branches integradas e validadas:** `fix/security-hardening` → `dev` → `main` → `prod` (sem deploy automático; detalhes em [`SECURITY_BRANCH_INTEGRATION.md`](./SECURITY_BRANCH_INTEGRATION.md))
- **Data:** 2026-12-11
- **Integridade preservada:** Arquitetura hexagonal, Java 21, Quarkus 4.0.1, identidade visual, contratos legítimos da API pública, base nacional `data/national/buscavet_estabelecimentos.csv` e resultados da calibração geográfica mantidos intactos.

---

## 1. Prioridade P0 — Vulnerabilidades Críticas

### `BV-SEC-001` — Account Takeover via `POST /api/auth/oidc/exchange`
- **Arquivos alterados:**
  - `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java`
  - `src/main/java/br/com/buscavet/application/service/AuthService.java`
  - `src/main/resources/META-INF/resources/js/main.js`
- **Mudança implementada:**
  - Removido integralmente o endpoint vulnerável `POST /api/auth/oidc/exchange`.
  - Autenticação social restrita aos callbacks OIDC validados criptograficamente pelo Quarkus OIDC (`@Tenant("google")`, `@Tenant("microsoft")`, `@Authenticated`) com `UserInfo` injetado via CDI (`Instance<UserInfo>`).
  - `AuthService#loginWithVerifiedOidc` exige `email_verified == true` e bloqueia vínculo silencioso com conta local pré-existente de outro provedor (prevenção de pre-account takeover).

### `BV-SEC-002` — Segredo JWT Hardcoded em Produção
- **Arquivos alterados:**
  - `src/main/java/br/com/buscavet/application/service/SessionTokenService.java`
  - `src/main/resources/application.properties`
- **Mudança implementada:**
  - Eliminado o fallback hardcoded de `buscavet.auth.jwt-secret` no perfil padrão/produção (`${BUSCAVET_JWT_SECRET:}`).
  - Adicionada validação fail-fast (`SessionTokenService#validateSecret`) que impede o boot em `LaunchMode.NORMAL` quando o segredo estiver ausente, possuir menos de 32 bytes ou corresponder a segredos de desenvolvimento/placeholder.
  - Suporte a rotação segura de chaves via `buscavet.auth.jwt-previous-secret` (`BUSCAVET_JWT_PREVIOUS_SECRET`), mantendo chaves isoladas apenas para `%dev` e `%test`.

### `BV-SEC-003` — Stored XSS na Vet Home + Token em `localStorage` + Proteção CSRF
- **Arquivos criados/alterados:**
  - `src/main/resources/META-INF/resources/js/vet-home.js`
  - `src/main/resources/META-INF/resources/js/main.js`
  - `src/main/java/br/com/buscavet/application/dto/AuthDtos.java`
  - `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java`
  - `src/main/java/br/com/buscavet/interfaces/rest/filter/CsrfProtectionFilter.java` *(novo)*
- **Mudança implementada:**
  - Eliminados **todos** os usos de `innerHTML` em `vet-home.js` (substituídos por `document.createElement`, `textContent` e `replaceChildren`).
  - Removido o campo `token` do corpo JSON `AuthResponse` e eliminada a gravação de tokens no `localStorage` em `main.js` e `vet-home.js` (migração integral para cookie `HttpOnly`).
  - Implementado padrão Double-Submit CSRF Cookie (`BUSCAVET_CSRF` + cabeçalho `X-CSRF-Token` verificado em tempo constante via `MessageDigest.isEqual`) em `CsrfProtectionFilter` para todas as mutações autenticadas por cookie.

### `BV-SEC-004` — CRUD Legado `/api/veterinarians` Sem Autenticação/Autorização
- **Arquivos alterados:**
  - `src/main/java/br/com/buscavet/domain/model/Vet.java`
  - `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/entities/VetJpaEntity.java`
  - `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/mappers/VetMapper.java`
  - `src/main/java/br/com/buscavet/application/service/VetService.java`
  - `src/main/java/br/com/buscavet/interfaces/rest/VetResource.java`
  - `src/main/resources/META-INF/resources/js/services/VeterinarianApiService.js`
- **Mudança implementada:**
  - Adicionado campo `ownerAccountId` ao domínio/entidade `Vet`.
  - `POST /api/veterinarians` exige autenticação (`401` para anônimos) e associa o registro ao `accountId` autenticado.
  - `PUT /api/veterinarians/{id}` e `DELETE /api/veterinarians/{id}` exigem que o chamador seja o proprietário do registro ou possua papel `ADMIN` (`403 Forbidden` para terceiros).
  - Atualizado `VeterinarianApiService#createVeterinarian` para enviar `credentials: "include"` e `X-CSRF-Token` a partir do cookie `BUSCAVET_CSRF`.

---

## 2. Prioridade P1 — Vulnerabilidades Altas

### `BV-SEC-005` — Recarga Administrativa `/api/establishments/reload` Exposta
- **Arquivos criados/alterados:**
  - `src/main/java/br/com/buscavet/application/service/AuthContextService.java` *(novo)*
  - `src/main/java/br/com/buscavet/interfaces/rest/VeterinaryEstablishmentResource.java`
  - `src/main/resources/application.properties`
- **Mudança implementada:**
  - Protegido `POST /api/establishments/reload` via `AuthContextService#requireAdmin` (exige papel `ADMIN` ou cabeçalho `X-Admin-Token` validado em tempo constante contra `BUSCAVET_ADMIN_API_TOKEN`).
  - Implementado cooldown configurável (`buscavet.establishments.reload-cooldown-seconds`) retornando `429 Too Many Requests` + `Retry-After` e log de auditoria estruturado.

### `BV-SEC-006` — Senhas e Hashes BCrypt em Logs
- **Arquivos alterados:**
  - `src/main/java/br/com/buscavet/application/service/AuthService.java`
  - `src/main/java/br/com/buscavet/application/dto/AuthDtos.java`
  - `src/main/java/br/com/buscavet/domain/model/VetAccount.java`
- **Mudança implementada:**
  - Removidos objetos completos de request/entidade dos logs; adotada allowlist estruturada (`accountId`, `provider`, `reason`).
  - Sobrescrito `toString()` com `[REDACTED]` em `RegisterRequest`, `LoginRequest`, `IssuedSession` e `VetAccount`.

### `BV-SEC-007` — Configuração OIDC Quebrada no Quarkus 4 (`named.*`)
- **Arquivos alterados:**
  - `src/main/resources/application.properties`
  - `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java`
- **Mudança implementada:**
  - Substituídas as 18 propriedades legadas `quarkus.oidc.named.*` pela sintaxe oficial do Quarkus 4 (`quarkus.oidc.google.*` e `quarkus.oidc.microsoft.*`) com `tenant-enabled`, `application-type=web-app`, `pkce-required=true`, `nonce-required=true` e `user-info-required=true`.
  - Corrigida injeção de `UserInfo` nos callbacks `@GET` (eliminando aviso `EndpointIndexer` de parâmetro de corpo).

### `BV-SEC-008` — Cookies, JWT Padrão RFC 7519 e Revogação Real no Logout
- **Arquivos criados/alterados:**
  - `src/main/java/br/com/buscavet/domain/repository/TokenRevocationRepository.java` *(novo)*
  - `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/entities/RevokedTokenEntity.java` *(novo)*
  - `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/repository/JpaTokenRevocationRepository.java` *(novo)*
  - `src/main/java/br/com/buscavet/application/service/SessionTokenService.java`
  - `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java`
- **Mudança implementada:**
  - Token migrado para JWT padrão HS256 RFC 7519 (`alg`, `typ`, `iss`, `aud`, `sub`, `role`, `jti`, `iat`, `nbf`, `exp`) sem PII no payload e verificação HMAC em tempo constante.
  - Cookie `BUSCAVET_SESSION` emitido com `HttpOnly=true`, `Secure` ativo por padrão em produção, `SameSite=Lax`, `Path=/` e `Max-Age` explícito.
  - `POST /api/auth/logout` revoga o `jti` na tabela `revoked_session_tokens` + cache em memória e expira os cookies `BUSCAVET_SESSION` e `BUSCAVET_CSRF`.

### `BV-SEC-009` — CORS Excessivamente Permissivo e Chave Inválida
- **Arquivos alterados:**
  - `src/main/resources/application.properties`
- **Mudança implementada:**
  - Substituído `quarkus.http.cors=true` / `origins=*` por `quarkus.http.cors.enabled=true` com lista explícita de origens por perfil (`BUSCAVET_CORS_ORIGINS`), métodos e cabeçalhos mínimos necessários.

### `BV-SEC-010` — Rate Limiting e Proteção do Proxy Nominatim
- **Arquivos criados/alterados:**
  - `src/main/java/br/com/buscavet/domain/repository/RateLimiter.java` *(novo)*
  - `src/main/java/br/com/buscavet/infrastructure/security/SlidingWindowRateLimiter.java` *(novo)*
  - `src/main/java/br/com/buscavet/interfaces/rest/filter/RateLimitFilter.java` *(novo)*
  - `src/main/java/br/com/buscavet/application/service/GeocodingService.java`
- **Mudança implementada:**
  - Implementado rate limiting proporcional por IP via porta hexagonal `RateLimiter` em `/api/auth/login`, `/api/auth/register`, `/api/vet-portal/public/profiles/*/service-requests`, `/api/geocoding/search` e `/api/establishments/reload` retornando HTTP `429` + `Retry-After`.
  - Adicionado cache limitado (2.000 entradas, TTL 30 min) em `GeocodingService` para proteger a cota do Nominatim.

### `BV-SEC-011` — Headers HTTP de Segurança e CSP Restritiva
- **Arquivos criados/alterados:**
  - `src/main/java/br/com/buscavet/interfaces/rest/filter/SecurityHeadersFilter.java` *(novo)*
  - `src/main/resources/META-INF/resources/js/theme-init.js` *(novo)*
  - `src/main/resources/META-INF/resources/index.html`
  - `src/main/resources/META-INF/resources/vet-home.html`
- **Mudança implementada:**
  - Extraído script inline anti-FOUC para `/js/theme-init.js`, permitindo `script-src` sem `'unsafe-inline'` nem `'unsafe-eval'`.
  - Filtro Vert.x global aplica `Content-Security-Policy` (com `frame-ancestors 'none'`), `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy`, `Strict-Transport-Security` (em HTTPS / `X-Forwarded-Proto: https`) e `Cache-Control: no-store, no-cache, must-revalidate, private` nas rotas autenticadas/privadas.

---

## 3. Prioridade P2 e P3 — Hardening Complementar

- **`BV-SEC-012` (Swagger/OpenAPI):** `quarkus.swagger-ui.always-include=false` fora de `%dev` (`application.properties`).
- **`BV-SEC-013` (Logs OIDC):** `quarkus.log.category."io.quarkus.oidc".level=${BUSCAVET_OIDC_LOG_LEVEL:INFO}` (`application.properties`).
- **`BV-SEC-014` (Privacidade e Paginação):** criado `PublicVetProfileResponse` (sem e-mail privado; aproxima coordenadas ~1 km quando `homeService=true`) e imposta paginação limitada (`size <= 100`) em `/api/vet-portal/public/profiles` e `/api/veterinarians`.
- **`BV-SEC-015` (Política de Senha, Anti-Enumeração, Validação e NPE):** senha 10–72 bytes + BCrypt cost 12 + verificação dummy timing-safe + mensagem neutra no cadastro; validação de latitude/longitude/tamanhos/listas + sanitização de caracteres de controle; DTO tipado `UpdateServiceRequestStatusPayload` no `PATCH`; respostas JSON normalizadas sem stack trace em `ApiExceptionMapper.java`; campos `Boolean`/`Double` em `VetProfileUpsertRequest` compatíveis com Jackson 3.
- **`BV-SEC-016` (SRI MapLibre GL 5.3.0):** adicionados hashes `sha384` verificados e `crossorigin="anonymous"` em `index.html`, `vet-home.html` e `scripts/geo_calibration/audit_exporter.py`.
- **`BV-SEC-017` (Protocolo URL `website`):** validação estrita `http://`/`https://` em `CsvEstablishmentParser#sanitizeHttpUrl` e `VeterinarianProfileView#sanitizeHttpUrl`.
- **`BV-SEC-018` (Docker):** `Dockerfile` refatorado (`COPY` do contexto local, sem `git clone`, sem `-DskipTests`, executa `mvn -B clean verify`, `USER 185`) + criado `.dockerignore`.
- **`BV-SEC-019` (Auditoria Geográfica):** eliminado `innerHTML` e escapado `</script>` em `audit_exporter.py`; adicionada `neutralize_spreadsheet_formula()` em `calibration_engine.py` para `audit_base.csv` e `calibration_reports.xlsx`.
- **`BV-SEC-020` / `BV-SEC-021` / `BV-SEC-022` (P3):** centralizada validação fail-closed em `AuthContextService`; adicionada limpeza transacional de solicitações órfãs (`deleteByVetProfileId`) ao excluir perfil; removidas dependências não usadas `quarkus-smallrye-jwt` e `quarkus-smallrye-jwt-build` do `pom.xml`; adicionada execução de `pytest` no `.github/workflows/ci.yml`; atualizadas chaves `menu.profile` em `pt-BR.json`, `en.json`, `es.json`.
