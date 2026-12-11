# Checklist de Validação e Regressão de Segurança — BuscaVet

Status atualizado após a implementação do pacote de correções na branch **`fix/security-hardening`** (evidências detalhadas em [`SECURITY_VALIDATION_REPORT.md`](./SECURITY_VALIDATION_REPORT.md)).

- `[x]` Validado automaticamente por teste executado e aprovado nesta branch.
- `[ ]` Pendente de validação manual/operacional em ambiente de homologação HTTPS ou com ferramentas externas.

---

## 1. Autenticação, Sessão e OAuth/OIDC (`BV-SEC-001`, `002`, `006`, `007`, `008`, `015`)

- [x] **Remoção de `/api/auth/oidc/exchange`:** `POST /api/auth/oidc/exchange` com JSON sintético retorna `404`/`405` (`SecurityHardeningTest`).
- [x] **Fail-fast de segredo em produção:** `SessionTokenService.validateSecret` em `LaunchMode.NORMAL` rejeita segredo vazio, < 32 bytes e defaults/placeholders (`SecurityHardeningTest`).
- [x] **Rejeição de token forjado:** token forjado/inválido é rejeitado com `401 Unauthorized` em `GET /api/auth/me` (`SecurityHardeningTest`).
- [x] **Revogação real no logout:** login → `POST /api/auth/logout` → reuso do cookie `BUSCAVET_SESSION` anterior em `GET /api/auth/me` retorna `401 Unauthorized` (`SecurityHardeningTest`).
- [x] **Atributos do cookie `BUSCAVET_SESSION`:** resposta de autenticação inclui `HttpOnly`, `SameSite=Lax`, `Path=/` e `Max-Age` explícito; `Secure=true` configurado como padrão de produção (`application.properties` + `SecurityHardeningTest`).
- [x] **Zero token em `localStorage`:** `token` removido do JSON de `/api/auth/*` e `localStorage.setItem` de token removido de `main.js` e `vet-home.js` (`SecurityHardeningTest`).
- [x] **Política de senhas e validação:** `POST /api/auth/register` rejeita (`400`) senha < 10 chars, > 72 bytes e e-mail inválido (`SecurityHardeningTest`).
- [x] **Prevenção de enumeração:** tentativa de registro duplicado utiliza mensagem neutra e login inexistente executa verificação BCrypt dummy em tempo equilibrado (`AuthService`).
- [x] **Higienização de logs:** `RegisterRequest`, `LoginRequest`, `IssuedSession` e `VetAccount` mascaram credenciais/hashes com `[REDACTED]` no `toString()`; logs em `AuthService` registram apenas `accountId` e `provider` (`SecurityHardeningTest`).
- [x] **Configuração Quarkus 4 OIDC/CORS:** boot e build Quarkus concluídos com **zero** warnings `Unrecognized configuration property` (`mvnw verify`).
- [x] **Validação de `email_verified` e anti pre-account takeover:** `AuthService#loginWithVerifiedOidc` rejeita `emailVerified=false` e bloqueia vínculo silencioso com conta `EMAIL` pré-existente (`SecurityHardeningTest`).
- [ ] **Validação E2E OIDC Google e Microsoft em homologação HTTPS:** testar login completo com `client_id`/`client_secret` reais após provisionamento das credenciais no ambiente de homologação.

---

## 2. Autorização e Controle de Acesso (`BV-SEC-004`, `005`, `014`, `020`)

- [x] **BFLA em `/api/veterinarians`:** `POST`, `PUT` e `DELETE /api/veterinarians` sem credencial retornam `401`; tentativas de terceiros sobre registros alheios retornam `403` (`VeterinarianResourceTest`).
- [x] **BFLA em `POST /api/establishments/reload`:** anônimo recebe `401`, conta `VET` recebe `403`, token inválido recebe `401`, `X-Admin-Token` válido recebe `200` e repetição dentro do cooldown recebe `429 + Retry-After` (`AdminReloadAndRateLimitSecurityTest`).
- [x] **BOLA / Isolamento horizontal no portal (`Vet A` vs `Vet B`):**
  - [x] `Vet B` tentando alterar status de solicitação pertencente a `Vet A` em `PATCH /api/vet-portal/me/service-requests/{id}/status` recebe `404` (`SecurityHardeningTest`).
  - [x] Operações `/api/vet-portal/me/*` derivam o proprietário exclusivamente do `accountId` autenticado no token validado (`AuthContextService`).
- [x] **Separação público vs privado:** `GET /api/vet-portal/public/profiles` omite `email` pessoal, aproxima coordenadas (`~1 km`) quando `homeService=true` e respeita paginação (`SecurityHardeningTest`).

---

## 3. XSS, CSRF, Frontend e Validação de Entrada (`BV-SEC-003`, `015`, `016`, `017`, `019`)

- [x] **Stored XSS na Vet Home (solicitações e convênios):** todos os usos de `innerHTML` eliminados em `vet-home.js` (substituídos por `createElement`/`textContent`/`replaceChildren`), validado em `SecurityHardeningTest`.
- [x] **Proteção CSRF (Double-Submit Cookie):** mutação autenticada por cookie sem `X-CSRF-Token` retorna `403`; com `X-CSRF-Token` correspondente retorna `200` (`SecurityHardeningTest`).
- [x] **URL `website` segura:** `CsvEstablishmentParser#sanitizeHttpUrl` e `VeterinarianProfileView#sanitizeHttpUrl` rejeitam `javascript:`/`data:` e aceitam apenas `http://`/`https://` (`SecurityHardeningTest`).
- [x] **Validação backend de perfil e solicitações:**
  - [x] `PUT /api/vet-portal/me/profile` rejeita (`400`) `latitude=99.5` fora de `[-90, 90]`, limites de texto e listas (`SecurityHardeningTest`).
  - [x] `PATCH /api/vet-portal/me/service-requests/{id}/status` com corpo `{}`/`null` retorna `400` (nunca `500`) (`SecurityHardeningTest`).
- [x] **SRI em assets CDN:** hashes `integrity="sha384-..."` e `crossorigin="anonymous"` verificados para MapLibre GL 5.3.0 em `index.html`, `vet-home.html` e `audit_exporter.py` (`SecurityHardeningTest` + `test_geo_calibration.py`).
- [x] **Auditoria geográfica:** escape de `</script>`, eliminação de `innerHTML` em `audit_viewer.html` e neutralização de fórmulas (`=`, `+`, `-`, `@`) preservando coordenadas negativas (`test_geo_calibration.py`).

---

## 4. Headers HTTP, CORS, Rate Limiting e Infraestrutura (`BV-SEC-009`, `010`, `011`, `012`, `013`, `018`, `021`, `022`)

- [x] **CORS restritivo:** origem autorizada (`https://app.buscavet.test`) permitida; origem maliciosa (`https://evil-attacker.example`) nunca refletida (`SecurityHardeningTest`).
- [x] **Headers HTTP de segurança:** respostas incluem `Content-Security-Policy` (sem `unsafe-inline` em `script-src`, com `frame-ancestors 'none'`), `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy` e `Strict-Transport-Security` em HTTPS (`SecurityHardeningTest`).
- [x] **Cache privado:** `/api/auth/me` retorna `Cache-Control: no-store` (`SecurityHardeningTest`).
- [x] **Rate limiting:** rajada acima do limite em `POST /api/auth/login` retorna `429 Too Many Requests` + `Retry-After` (`AdminReloadAndRateLimitSecurityTest`).
- [x] **Produção limpa:** `quarkus.swagger-ui.always-include=false` fora de `%dev` e `io.quarkus.oidc` configurado em `INFO` por padrão.
- [x] **Integridade de exclusão de perfil:** `DELETE /api/vet-portal/me/profile` remove solicitações vinculadas transacionalmente (`SecurityHardeningTest`).
- [x] **Build e suítes automatizadas nas 4 branches (`fix/security-hardening`, `dev`, `main`, `prod`):** `./mvnw clean verify -B` (35/35 testes), `pytest tests/test_geo_calibration.py -v` (15/15 testes) e validação Node.js ESM/i18n/SRI (22 JS / 3 JSON / 2 HTML) aprovados sem regressões.
- [ ] **Scanners SAST/SCA/DAST externos (Trivy, Gitleaks, Semgrep, OWASP ZAP baseline):** executar em pipeline CI e ambiente de homologação HTTPS antes da publicação em produção.
- [ ] **Pinagem de digests SHA-256 no `Dockerfile` e migração controlada para Flyway/FKs em PostgreSQL:** agendar para janela de infraestrutura/banco.
