# Relatório Completo de Auditoria de Segurança — BuscaVet

- **Alvo:** Aplicação Web e API REST **BuscaVet** (Backend Java 21 / Quarkus 4, Frontend ES Modules + MapLibre GL, Pipeline Nacional de Dados e Calibração Geográfica)
- **Commit Auditado (Baseline):** `6bedb25` (branch `main`, preservada intacta)
- **Branch de Remediação:** `fix/security-hardening` (revisão e validação em `2026-12-11`)
- **Data da Auditoria:** 2026-12-10
- **Natureza:** Auditoria defensiva caixa-branca seguida de remediação controlada e validação automatizada (ver [`SECURITY_FIXES_CHANGELOG.md`](./SECURITY_FIXES_CHANGELOG.md) e [`SECURITY_VALIDATION_REPORT.md`](./SECURITY_VALIDATION_REPORT.md))
- **Referenciais:** OWASP Top 10 (2021), OWASP API Security Top 10 (2023), OWASP ASVS 4.0, NIST SP 800-63B, CVSS v4.0

> **Atualização Pós-Hardening (`fix/security-hardening` → `dev` → `main` → `prod` — 2026-12-11):** Todos os **4 achados Críticos** (`BV-SEC-001` a `BV-SEC-004`), todos os **7 achados Altos** (`BV-SEC-005` a `BV-SEC-011`) e os **8 achados Médios** (`BV-SEC-012` a `BV-SEC-019`) foram corrigidos/mitigados e validados nas 4 branches (`35/35` testes Java/Quarkus, `15/15` testes Python e `22 JS / 3 JSON / 2 HTML` frontend). Os relatórios completos constam em [`SECURITY_FINAL_INTEGRATION_REPORT.md`](./SECURITY_FINAL_INTEGRATION_REPORT.md), [`SECURITY_BRANCH_INTEGRATION.md`](./SECURITY_BRANCH_INTEGRATION.md), [`SECURITY_FIXES_CHANGELOG.md`](./SECURITY_FIXES_CHANGELOG.md) e [`SECURITY_VALIDATION_REPORT.md`](./SECURITY_VALIDATION_REPORT.md). O registro histórico da linha de base (`6bedb25`) permanece preservado abaixo para rastreabilidade.

---

## A. Resumo Executivo

### Estado Geral da Segurança
A aplicação BuscaVet apresenta boa organização arquitetural (arquitetura hexagonal, consultas JPA parametrizadas, container executando com usuário não-root `UID 185` e separação estrutural entre a base nacional CSV e o banco transacional). **Contudo, a camada de autenticação, autorização e proteção contra XSS contém vulnerabilidades críticas diretamente exploráveis** que permitem tomada total de contas de veterinários, manipulação não autorizada de registros no banco e execução de código JavaScript arbitrário no portal autenticado **Vet Home**.

### Principais Riscos Identificados
1. **Tomada de conta (Account Takeover) sem autenticação (`BV-SEC-001`):** o endpoint público `POST /api/auth/oidc/exchange` aceita e-mail e provedor enviados diretamente pelo cliente sem validar qualquer token OIDC, emitindo sessão válida para qualquer conta existente por e-mail.
2. **Forjamento de tokens de sessão via segredo padrão commitado (`BV-SEC-002`):** `buscavet.auth.jwt-secret` possui valor padrão público no repositório; se a variável de ambiente não for definida em produção, qualquer atacante pode assinar tokens HMAC-SHA256 válidos para qualquer `accountId`.
3. **Stored XSS na Vet Home com roubo de token em `localStorage` (`BV-SEC-003`):** solicitações públicas (`POST /api/vet-portal/public/profiles/{id}/service-requests`) são renderizadas via `innerHTML` sem sanitização em `vet-home.js`, permitindo execução de script na sessão autenticada do veterinário e exfiltração de `buscavet:auth-token`.
4. **Endpoints CRUD e operacionais sem autenticação (`BV-SEC-004`, `BV-SEC-005`):** `POST/PUT/DELETE /api/veterinarians` e `POST /api/establishments/reload` estão acessíveis publicamente sem autenticação ou controle de perfil.
5. **Vazamento de credenciais em logs (`BV-SEC-006`) e OIDC quebrado no Quarkus 4 (`BV-SEC-007`):** senhas em texto puro e hashes BCrypt são registrados em logs no `AuthService`, enquanto todas as 18 propriedades `quarkus.oidc.named.*` são ignoradas pelo Quarkus 4.

### Quantidade de Achados por Severidade

| Severidade | Quantidade | Identificadores |
| :--- | ---: | :--- |
| **Crítico** | **4** | `BV-SEC-001`, `BV-SEC-002`, `BV-SEC-003`, `BV-SEC-004` |
| **Alto** | **7** | `BV-SEC-005`, `BV-SEC-006`, `BV-SEC-007`, `BV-SEC-008`, `BV-SEC-009`, `BV-SEC-010`, `BV-SEC-011` |
| **Médio** | **8** | `BV-SEC-012`, `BV-SEC-013`, `BV-SEC-014`, `BV-SEC-015`, `BV-SEC-016`, `BV-SEC-017`, `BV-SEC-018`, `BV-SEC-019` |
| **Baixo** | **3** | `BV-SEC-020`, `BV-SEC-021`, `BV-SEC-022` |
| **Informativo** | **2** | `BV-SEC-023`, `BV-SEC-024` |
| **Total** | **24** | — |

### Módulos Mais Críticos
1. **Autenticação e Sessão** (`AuthResource.java`, `AuthService.java`, `SessionTokenService.java`, `application.properties`)
2. **Portal Vet Home** (`vet-home.js`, `vet-home.html`, `VetAccountResource.java`, `VetAccountManagementService.java`)
3. **API Legada e Operacional** (`VetResource.java`, `VeterinaryEstablishmentResource.java`)
4. **Configuração HTTP, Infraestrutura e Build** (`application.properties`, `Dockerfile`, `.github/workflows/ci.yml`)

---

## B. Escopo e Metodologia

O detalhamento integral do escopo, lista de arquivos inspecionados, ferramentas disponíveis e limitações está documentado em [`SECURITY_SCOPE.md`](./SECURITY_SCOPE.md).

- **Análise estática manual completa (SAST manual):** todos os recursos REST (`interfaces/rest/`), serviços de aplicação (`application/service/`), DTOs, entidades e repositórios JPA/CSV (`infrastructure/persistence/`), clientes HTTP externos (`NominatimGeocodingAdapter`, `OpenStreetMapVeterinaryAdapter`), todo o frontend (`index.html`, `vet-home.html`, `js/**/*.js`, `css/styles.css`), scripts de ETL/calibração (`scripts/`), `application.properties`, `pom.xml`, `Dockerfile`, `.github/workflows/ci.yml`, `.gitignore` e histórico Git para arquivos sensíveis.
- **Verificações automatizadas executadas (não destrutivas):**
  - Execução da suíte JUnit/Quarkus (`./mvnw test -B`): `22/22` testes passaram; captura real de 19 warnings `Unrecognized configuration property` emitidos pelo Quarkus 4 na inicialização.
  - Varredura estática de sinks XSS/storage/redirecionamentos no frontend e de anotações/headers de segurança no backend.
  - Inspeção de prefixos de fórmula (CSV Injection) nos `48.276` registros de `data/national/buscavet_estabelecimentos.csv`.
  - Verificação do histórico Git por arquivos `.env`, `.pem`, `.key`, credenciais e segredos.
- **Testes não executados (e justificativa):**
  - Ferramentas externas (`semgrep`, `trivy`, `gitleaks`, `zap.sh`, `dependency-check`) não estão instaladas no ambiente (conforme regra da auditoria, não foram instaladas sem autorização).
  - Testes dinâmicos (DAST) contra produção ou captura de headers HTTP de produção não foram executados por ausência de autorização explícita para testes em produção.

---

## C. Inventário de Superfície de Ataque

### 1. Endpoints REST Mapeados (21 rotas + Swagger/OpenAPI)

| Método | Caminho | Finalidade | Autenticação Atual | Autorização Atual | Entrada | Retorno | Principais Riscos |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `POST` | `/api/auth/register` | Cadastro de conta vet | Pública | Nenhuma | `fullName`, `email`, `password` | `token`, `user`, cookie | Senha fraca (6 chars), enumeração, log de senha/hash, sem rate limit |
| `POST` | `/api/auth/login` | Login e-mail/senha | Pública | Nenhuma | `email`, `password` | `token`, `user`, cookie | Sem rate limit/brute-force, cookie sem `Secure`, sem revogação |
| `POST` | `/api/auth/oidc/exchange` | Troca de dados OIDC | **Pública (Falha!)** | **Nenhuma** | `provider`, `email`, `fullName`, `subject` | `token`, `user`, cookie | **CRÍTICO:** Account Takeover arbitrário sem verificação OIDC (`BV-SEC-001`) |
| `GET` | `/api/auth/oidc/{provider}/start` | Inicia fluxo OIDC | Pública | Nenhuma | `provider` (`google`/`microsoft`) | Redirect 303 | OIDC desabilitado/quebrado por prefixo `named.*` (`BV-SEC-007`) |
| `GET` | `/api/auth/oidc/google/callback` | Callback OIDC Google | `@Authenticated` + `@Tenant("google")` | OIDC Quarkus | `UserInfo` | Redirect + cookie | Config OIDC ignorada; vínculo por e-mail sem `email_verified` |
| `GET` | `/api/auth/oidc/microsoft/callback` | Callback OIDC Microsoft | `@Authenticated` + `@Tenant("microsoft")` | OIDC Quarkus | `UserInfo` | Redirect + cookie | Config OIDC ignorada; vínculo por e-mail sem `email_verified` |
| `GET` | `/api/auth/me` | Dados da conta atual | Bearer ou cookie | Manual (`resolveAccountId`) | Header/Cookie | `AuthUserResponse` | Sem `Cache-Control: no-store`; token forjável se segredo padrão ativo |
| `POST` | `/api/auth/logout` | Encerra sessão | Pública | Nenhuma | Cookie/OIDC | Expira cookie | Token assinado continua válido por 24h (sem revogação server-side) |
| `GET` | `/api/vet-portal/public/profiles` | Lista perfis públicos | Pública | Nenhuma | `lat`, `lng`, `radiusKm` | `List<VetProfileResponse>` | Sem paginação/limite; expõe e-mail, telefone, CRMV e coords exatas |
| `GET` | `/api/vet-portal/public/profiles/{id}` | Perfil público por ID | Pública | Nenhuma | `id`, `lat`, `lng` | `VetProfileResponse` | Exposição excessiva de dados (mesmo DTO do perfil privado) |
| `POST` | `/api/vet-portal/public/profiles/{id}/service-requests` | Cria chamado para vet | Pública | Nenhuma | `tutorName`, `petName`, `notes`, etc. | `ServiceRequestResponse` | **CRÍTICO:** Vetor de Stored XSS na Vet Home (`BV-SEC-003`) + spam sem rate limit |
| `GET` | `/api/vet-portal/me/profile` | Obtém próprio perfil | Bearer ou cookie | `accountId` do token | Header/Cookie | `VetProfileResponse` | Sem `Cache-Control: no-store`; autorização manual (fail-open) |
| `PUT` | `/api/vet-portal/me/profile` | Cria/atualiza perfil | Bearer ou cookie | `accountId` do token | `VetProfileUpsertRequest` | `VetProfileResponse` | Validação fraca (lat/lon fora de faixa, listas JSON sem limite, XSS em convênios) |
| `DELETE` | `/api/vet-portal/me/profile` | Exclui próprio perfil | Bearer ou cookie | `accountId` do token | Header/Cookie | 204 | Deixa `vet_service_requests` órfãos no banco |
| `GET` | `/api/vet-portal/me/service-requests` | Lista chamados do vet | Bearer ou cookie | `profile.id` do dono | Header/Cookie | `List<ServiceRequestResponse>` | Payload XSS entregue à Vet Home (`BV-SEC-003`) |
| `PATCH` | `/api/vet-portal/me/service-requests/{requestId}/status` | Atualiza status | Bearer ou cookie | `findByIdAndVetProfileId` | `{ status }` | `ServiceRequestResponse` | NPE (HTTP 500) se `body == null` |
| `GET` | `/api/veterinarians` | Lista veterinários (legado) | Pública | Nenhuma | `lat`, `lng`, `radiusKm` | `List<VetResponse>` | Sem paginação/limite; expõe e-mail, telefone e CRMV |
| `GET` | `/api/veterinarians/{id}` | Busca vet por ID (legado) | Pública | Nenhuma | `id` | `VetResponse` | Exposição de e-mail e telefone |
| `POST` | `/api/veterinarians` | Cadastra vet (legado) | **Pública (Falha!)** | **Nenhuma** | `VetCreateRequest` | `VetResponse` | **CRÍTICO:** Escrita não autenticada no banco (`BV-SEC-004`) |
| `PUT` | `/api/veterinarians/{id}` | Atualiza vet (legado) | **Pública (Falha!)** | **Nenhuma** | `VetCreateRequest` | `VetResponse` | **CRÍTICO:** Alteração de registros de terceiros sem auth (`BV-SEC-004`) |
| `DELETE` | `/api/veterinarians/{id}` | Exclui vet (legado) | **Pública (Falha!)** | **Nenhuma** | `id` | 204 | **CRÍTICO:** Exclusão arbitrária de dados sem auth (`BV-SEC-004`) |
| `GET` | `/api/specialties` | Lista especialidades | Pública | Nenhuma | — | `List<SpecialtyResponse>` | Baixo risco (dados de referência) |
| `GET` | `/api/establishments/nearby` | Clínicas por proximidade | Pública | Nenhuma | `lat`, `lng`, `radiusKm`, filtros | `List<VeterinaryEstablishmentResponse>` | Dados públicos (RFB/OSM); limite 300 ok |
| `GET` | `/api/establishments/bounds` | Clínicas no viewport | Pública | Nenhuma | `south`, `west`, `north`, `east` | `List<VeterinaryEstablishmentResponse>` | Dados públicos; limite 300 ok |
| `GET` | `/api/establishments/{id}` | Ficha de estabelecimento | Pública | Nenhuma | `id`, `lat`, `lng` | `VeterinaryEstablishmentResponse` | Campo `website` sem validação de protocolo no frontend (`BV-SEC-017`) |
| `GET` | `/api/establishments/status` | Estatísticas da base | Pública | Nenhuma | — | `DatasetStatus` | Expõe modo de armazenamento e contagens internas |
| `POST` | `/api/establishments/reload` | Recarrega CSV em memória | **Pública (Falha!)** | **Nenhuma** | — | `DatasetStatus` | **ALTO:** Endpoint administrativo exposto + risco de DoS (`BV-SEC-005`) |
| `GET` | `/api/geocoding/search` | Busca cidade/CEP | Pública | Nenhuma | `q` (<= 200 chars) | `GeocodingResponse` | Sem rate limiting no proxy para Nominatim (`BV-SEC-010`) |
| `GET` | `/api/health/nearby` | Health check | Pública | Nenhuma | — | Texto simples | Baixo risco |
| `GET` | `/q/swagger-ui` e `/q/openapi` | Documentação interativa | Pública (em prod!) | Nenhuma | — | OpenAPI / UI | **MÉDIO:** Exposição da superfície completa em produção (`BV-SEC-012`) |

### 2. Recursos Estáticos e Dependências Externas
- **Frontend estático:** `/index.html`, `/vet-home.html`, `/css/styles.css`, `/js/**/*.js`, `/assets/images/*`.
- **Serviços externos consumidos:** `unpkg.com` (MapLibre GL JS 5.3.0 — sem SRI), `tiles.openfreemap.org` (map tiles), `nominatim.openstreetmap.org` (geocodificação backend), `maps.mail.ru` / `overpass-api.de` (Overpass opcional, desativado por padrão), `accounts.google.com` e `login.microsoftonline.com` (OIDC).

---

## D. Vulnerabilidades Encontradas

---

### `BV-SEC-001` — Account Takeover Sem Autenticação via `POST /api/auth/oidc/exchange`
- **Severidade:** **Crítico** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `9.8` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:H/VI:H/VA:L/SC:N/SI:N/SA:N` — explorável remotamente, sem privilégios, sem interação, comprometimento total de confidencialidade e integridade de contas).
- **Localização:** `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java:67-73` e `src/main/java/br/com/buscavet/application/service/AuthService.java:88-114`
- **Endpoint afetado:** `POST /api/auth/oidc/exchange` (`AuthResource#exchangeOidc` → `AuthService#loginWithOidc`)
- **Descrição técnica:** O endpoint aceita um objeto JSON `OidcLoginRequest(provider, email, fullName, subject)` diretamente do cliente HTTP sem nenhuma anotação `@Authenticated`, sem validar `id_token` ou assinatura do Google/Microsoft, e chama `authService.loginWithOidc(request)`. O serviço busca qualquer conta existente via `findByEmail(normalizedEmail)` (inclusive contas criadas com e-mail e senha) e retorna um token de sessão válido + cookie `BUSCAVET_SESSION`.
- **Evidência observada:** `AuthResource.java:67-73` não possui controle de autenticação nem validação de token OIDC; `AuthService.java:100-101` realiza fallback direto para `accountRepository.findByEmail(normalizedEmail)` e emite `buildAuthResponse(account)`.
- **Cenário de exploração (descritivo):** Um atacante externo obtém o endereço de e-mail de qualquer veterinário cadastrado (exposto publicamente em `/api/vet-portal/public/profiles` ou `/api/veterinarians`), envia uma requisição `POST` para `/api/auth/oidc/exchange` informando `provider: "GOOGLE"` e o e-mail da vítima, e recebe imediatamente o token JWT/cookie da sessão autenticada da vítima.
- **Impacto potencial:** Tomada completa de qualquer conta de veterinário, leitura de todas as solicitações privadas de atendimento, alteração/exclusão de perfis, alteração de localização no mapa e criação ilimitada de contas falsas.
- **Recomendação de correção:** Remover completamente o endpoint `POST /api/auth/oidc/exchange` (o fluxo server-side via `/api/auth/oidc/{provider}/callback` protegido por Quarkus OIDC já cumpre esse papel). Caso uma troca de token para cliente mobile seja necessária no futuro, exigir validação criptográfica real do `id_token` contra o JWKS oficial do provedor (verificando assinatura RS256, `iss`, `aud`, `exp` e `email_verified=true`).
- **Teste de validação:** Confirmar que `POST /api/auth/oidc/exchange` retorna HTTP `404` (removido) ou `401/403` sem `id_token` criptograficamente validado.

---

### `BV-SEC-002` — Segredo de Assinatura de Sessão (`jwt-secret`) Hardcoded como Default no Repositório Público
- **Severidade:** **Crítico** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `9.3` (`CVSS:4.0/AV:N/AC:L/AT:P/PR:N/UI:N/VC:H/VI:H/VA:L/SC:N/SI:N/SA:N` — condicionado à ausência da variável `BUSCAVET_JWT_SECRET` em produção, permitindo forjamento arbitrário de sessões).
- **Localização:** `src/main/resources/application.properties:36` e `src/main/java/br/com/buscavet/application/service/SessionTokenService.java:20-25`
- **Método afetado:** `SessionTokenService#<init>`, `SessionTokenService#issueToken`, `SessionTokenService#verifyAndExtractAccountId`
- **Descrição técnica:** `buscavet.auth.jwt-secret` define um valor padrão fixo diretamente no repositório público (`${BUSCAVET_JWT_SECRET:dev-only-change-in-production-min-32-chars-secret-key}`). O construtor de `SessionTokenService` aceita esse segredo sem validar se a aplicação está em perfil de produção, sem exigir entropia mínima e sem bloquear o startup caso o segredo padrão esteja em uso.
- **Evidência observada:** `application.properties:36` contém o fallback textual público; `SessionTokenService.java:20-25` converte a string diretamente para `secretBytes` sem qualquer validação de ambiente ou comprimento mínimo.
- **Cenário de exploração (descritivo):** Caso o ambiente de produção (ex.: Render) seja implantado sem a variável `BUSCAVET_JWT_SECRET` definida, um atacante que leia o código público gera localmente um token no formato `base64url(accountId:base64url(email):expiresAt).hmacSha256(...)` para qualquer `accountId` sequencial (`1`, `2`, `3`...), assumindo qualquer conta sem conhecer a senha.
- **Impacto potencial:** Comprometimento global de todas as contas autenticadas da plataforma.
- **Recomendação de correção:** Remover o valor padrão em produção (deixar `buscavet.auth.jwt-secret=${BUSCAVET_JWT_SECRET}` obrigatório, mantendo fallback apenas em `%dev` e `%test`) e adicionar validação fail-fast no construtor de `SessionTokenService` rejeitando inicialização em `%prod` se o segredo tiver menos de 32 bytes ou corresponder a placeholders conhecidos.
- **Teste de validação:** Iniciar a aplicação em perfil `prod` sem `BUSCAVET_JWT_SECRET` e verificar falha imediata no boot; validar rejeição de tokens assinados com o segredo de desenvolvimento.

---

### `BV-SEC-003` — Stored XSS na Vet Home via Solicitações de Atendimento Públicas + Exposição do Token em `localStorage`
- **Severidade:** **Crítico** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `9.3` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:P/VC:H/VI:H/VA:N/SC:H/SI:H/SA:N` — injeção não autenticada persistente executada no contexto autenticado do veterinário, agravada por token em `localStorage` e ausência de CSP).
- **Localização:** `src/main/resources/META-INF/resources/js/vet-home.js:384-398` (e `101-106`), `src/main/resources/META-INF/resources/js/main.js:497`, `src/main/resources/META-INF/resources/js/vet-home.js:28`, `src/main/java/br/com/buscavet/interfaces/rest/VetAccountResource.java:61-69`
- **Endpoint / método afetado:** `POST /api/vet-portal/public/profiles/{id}/service-requests` → `VetHomeController#renderRequestsAndMetrics` e `VetHomeController#renderInsurances`
- **Descrição técnica:** O endpoint público `POST /api/vet-portal/public/profiles/{id}/service-requests` armazena `tutorName`, `petName`, `petSpecies`, `serviceType`, `insuranceName` e `notes` sem sanitização. Quando o veterinário abre `/vet-home.html` e visualiza suas solicitações, `vet-home.js:384-398` interpola todos esses campos diretamente em `this.requestsListEl.innerHTML`. De forma análoga, `renderInsurances()` (`vet-home.js:101-106`) interpola nomes de convênios em `innerHTML`. Como `main.js:497` armazena o token de sessão em `window.localStorage.setItem("buscavet:auth-token", data.token)` e não existe header `Content-Security-Policy`, qualquer script injetado consegue ler o token de sessão e executar requisições autenticadas em nome do veterinário.
- **Evidência observada:** Interpolação direta em template literals atribuídos a `.innerHTML` nas linhas `101-106` e `384-398` de `vet-home.js`, sem uso de `textContent`, DOM APIs seguras ou biblioteca de sanitização.
- **Cenário de exploração (descritivo):** Um atacante anônimo envia uma solicitação de atendimento pública para o perfil de um veterinário contendo marcação HTML/JavaScript nos campos `tutorName`, `petName` ou `notes`. Assim que o veterinário acessa a aba de solicitações na Vet Home, o navegador executa o código na origem da aplicação, podendo extrair o Bearer token de `localStorage` ou acionar `PUT/DELETE /api/vet-portal/me/profile`.
- **Impacto potencial:** Sequestro de sessão de veterinários autenticados, roubo de dados pessoais/comerciais e alteração/exclusão de perfis.
- **Recomendação de correção:** Substituir todos os usos de `innerHTML` em `vet-home.js` por criação segura de elementos DOM (`document.createElement` + `textContent`), seguindo o padrão já usado em `VeterinarianProfileView.js`; remover o armazenamento de token em `localStorage` (usar exclusivamente cookie `HttpOnly; Secure; SameSite=Lax`); adicionar header `Content-Security-Policy` restritivo.
- **Teste de validação:** Criar solicitação sintética contendo caracteres HTML (`<`, `>`, `"`, `'`) em todos os campos e verificar no DOM da Vet Home que são renderizados estritamente como texto literal sem criação de nós HTML extras.

---

### `BV-SEC-004` — Endpoints CRUD Legados de Veterinários Sem Autenticação ou Autorização (`/api/veterinarians`)
- **Severidade:** **Crítico** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `9.1` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:H/VA:H/SC:N/SI:N/SA:N` — escrita, modificação e exclusão irrestritas de registros no banco sem autenticação).
- **Localização:** `src/main/java/br/com/buscavet/interfaces/rest/VetResource.java:61-88`
- **Endpoints afetados:** `POST /api/veterinarians`, `PUT /api/veterinarians/{id}`, `DELETE /api/veterinarians/{id}`
- **Descrição técnica:** Embora o botão do drawer antigo tenha sido substituído no cabeçalho de `index.html`, os endpoints de escrita e exclusão em `VetResource.java` permanecem ativos, publicados no OpenAPI/Swagger e totalmente sem autenticação ou controle de autorização (BFLA / Broken Access Control).
- **Evidência observada:** `VetResource.java:61-88` não possui `@Authenticated`, `@RolesAllowed` nem verificação de sessão/propriedade.
- **Cenário de exploração (descritivo):** Qualquer cliente não autenticado pode invocar `DELETE /api/veterinarians/{id}` em sequência para apagar toda a tabela `vets`, ou `PUT /api/veterinarians/{id}` para substituir contatos (telefone/e-mail/localização) de profissionais legítimos por contatos fraudulentos.
- **Impacto potencial:** Destruição de dados persistidos, desfiguração de cadastros públicos e direcionamento de tutores para golpistas.
- **Recomendação de correção:** Descontinuar/remover os endpoints legados de escrita (`POST/PUT/DELETE /api/veterinarians`) caso substituídos pela Vet Home (`/api/vet-portal`), ou exigir autenticação e verificação estrita de propriedade/papel administrativo (`@RolesAllowed("ADMIN")`).
- **Teste de validação:** Invocar `POST`, `PUT` e `DELETE /api/veterinarians` sem credenciais e confirmar retorno `401 Unauthorized` (ou `404`/`405` se removidos).

---

### `BV-SEC-005` — Endpoint Administrativo `POST /api/establishments/reload` Exposto Sem Autenticação
- **Severidade:** **Alto** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `7.8` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:N/VI:L/VA:H/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/java/br/com/buscavet/interfaces/rest/VeterinaryEstablishmentResource.java:102-107` e `src/main/java/br/com/buscavet/application/service/VeterinaryEstablishmentService.java:134-138`
- **Endpoint afetado:** `POST /api/establishments/reload`
- **Descrição técnica:** O endpoint administrativo de recarga completa da base nacional CSV (`48.276` linhas, ~21,7 MB, reconstrução do índice espacial em memória e limpeza de `discoveredTiles`) não possui autenticação, autorização nem limitação de taxa.
- **Evidência observada:** `VeterinaryEstablishmentResource.java:102-107` expõe `@POST @Path("/reload")` sem nenhuma anotação de segurança; `CsvVeterinaryEstablishmentRepository#reload()` executa parsing completo sob `synchronized (mutationLock)` levando ~1,6s–3,0s por chamada.
- **Cenário de exploração (descritivo):** Chamadas concorrentes ou repetidas de clientes não autenticados a `POST /api/establishments/reload` saturam CPU, memória heap e o lock de mutação do repositório, degradando a disponibilidade das consultas de mapa para todos os usuários.
- **Impacto potencial:** Negação de serviço (DoS) por exaustão de recursos e exposição de operação administrativa (OWASP API5 — BFLA).
- **Recomendação de correção:** Proteger `POST /api/establishments/reload` com autenticação administrativa forte (`@RolesAllowed("ADMIN")` ou token administrativo dedicado via header comparado em tempo constante) ou restringi-lo à interface interna/localhost, além de adicionar cooldown mínimo entre recargas.
- **Teste de validação:** Confirmar HTTP `401/403` para requisições sem credencial administrativa em `POST /api/establishments/reload`.

---

### `BV-SEC-006` — Registro de Senha em Texto Puro e Hash BCrypt em Logs de Aplicação
- **Severidade:** **Alto** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `7.5` (`CVSS:4.0/AV:L/AC:L/AT:N/PR:L/UI:N/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N` — agravado em ambientes cloud com agregadores centralizados de log).
- **Localização:** `src/main/java/br/com/buscavet/application/service/AuthService.java:44` e `src/main/java/br/com/buscavet/application/service/AuthService.java:66`
- **Método afetado:** `AuthService#register`
- **Descrição técnica:** Na linha 44, `log.warn("Falha ao registrar nova conta: dados incompletos - {}", request)` chama `RegisterRequest#toString()`, que imprime o campo `password` em **texto puro** sempre que `fullName` ou `email` estiver vazio. Na linha 66, `log.info("Nova conta registrada com sucesso para o e-mail: {}", saved)` chama `VetAccount#toString()`, imprimindo `passwordHash` (hash BCrypt completo), `email`, `fullName` e `providerSubject` em logs `INFO` de produção.
- **Evidência observada:** `AuthDtos.RegisterRequest` (`AuthDtos.java:8-12`) e `VetAccount` são Java `record`s sem override de `toString()`, expondo todos os componentes na interpolação de log.
- **Cenário de exploração (descritivo):** Qualquer pessoa com acesso a logs de plataforma (Render, SIEM, backups de log ou suporte) obtém senhas em texto puro de tentativas parciais de cadastro e hashes BCrypt de todas as contas registradas.
- **Impacto potencial:** Vazamento de credenciais de usuários e violação de proteção de dados pessoais (LGPD).
- **Recomendação de correção:** Logar exclusivamente identificadores não sensíveis (`accountId` e domínio/status da operação); sobrescrever `toString()` em `RegisterRequest`, `LoginRequest` e `VetAccount` mascarando `password` e `passwordHash`.
- **Teste de validação:** Executar testes de registro válido e incompleto capturando o appender de logs e validar ausência de valores de senha e prefixos `$2a$`/`$2b$`/`$2y$` na saída.

---

### `BV-SEC-007` — Configuração OIDC Google/Microsoft Quebrada no Quarkus 4 e Vínculo Inseguro de Contas por E-mail
- **Severidade:** **Alto** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `7.7` (`CVSS:4.0/AV:N/AC:H/AT:N/PR:N/UI:P/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/resources/application.properties:44-66`, `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java:85-120`, `src/main/java/br/com/buscavet/application/service/AuthService.java:88-114`
- **Descrição técnica:**
  1. **Configuração OIDC ignorada:** Todas as 18 propriedades de Google e Microsoft utilizam o prefixo inexistente `quarkus.oidc.named.<tenant>.*` em vez de `quarkus.oidc.<tenant>.*` (com `tenant-enabled` e `application-type=web-app`). Durante a inicialização real do Quarkus 4, todas foram descartadas com `WARN Unrecognized configuration property`.
  2. **Pre-Account Takeover / Vínculo sem `email_verified`:** `AuthResource#handleOidcUser` não verifica a claim `email_verified=true` no `UserInfo`/ID Token, e `AuthService#loginWithOidc` (`line 100-101`) associa automaticamente qualquer conta local existente pelo e-mail — mesmo se a conta local foi criada com `provider="EMAIL"` e senha (potencialmente pré-criada por um atacante antes do usuário real entrar via Google/Microsoft, já que não há verificação de e-mail no cadastro local!).
  3. **Placeholders de segredos OIDC:** `client-id` e `credentials.secret` possuem valores placeholder padrão no `application.properties`.
- **Evidência observada:** 18 warnings reais capturados na execução de `./mvnw test -B`; ausência de checagem de `email_verified` em `AuthResource.java:101-120`; fallback `findByEmail` em `AuthService.java:101`.
- **Cenário de exploração (descritivo):** Um atacante pré-cadastra o e-mail corporativo de um veterinário via `/api/auth/register` (sem verificação de e-mail) com uma senha conhecida. Posteriormente, quando o veterinário acessa via OIDC (quando corrigido), `loginWithOidc` o conecta à conta pré-criada — permitindo que o atacante continue acessando a conta do veterinário usando a senha que registrou anteriormente.
- **Impacto potencial:** Inoperância do login social em produção e risco de Pre-Account Takeover assim que o OIDC for corrigido.
- **Recomendação de correção:** Corrigir os prefixos para `quarkus.oidc.google.*` e `quarkus.oidc.microsoft.*` com `tenant-enabled`; validar explicitamente `email_verified == true` no `UserInfo`/ID token (e validar `iss`/`aud` conforme provedor); habilitar PKCE (`quarkus.oidc.<tenant>.authentication.pkce-required=true`); não vincular automaticamente OIDC a conta local `EMAIL` não verificada (exigir verificação de e-mail no cadastro local ou reautenticação explícita antes do vínculo).
- **Teste de validação:** Subir o Quarkus e verificar zero warnings `Unrecognized configuration property` para OIDC; testar que login OIDC sem `email_verified=true` é rejeitado e não realiza hijack de conta `EMAIL` não verificada.

---

### `BV-SEC-008` — Cookie de Sessão Sem `Secure`/`Max-Age`, Formato Customizado de Token e Ausência de Revogação no Logout
- **Severidade:** **Alto** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `7.4` (`CVSS:4.0/AV:N/AC:H/AT:P/PR:N/UI:P/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java:113-118, 131-148, 161-166` e `src/main/java/br/com/buscavet/application/service/SessionTokenService.java:14-73`
- **Descrição técnica:**
  1. O cookie `BUSCAVET_SESSION` não define `.secure(true)` (pode trafegar em texto claro caso haja acesso HTTP ou downgrade TLS) e não define `.maxAge(...)` alinhado ao TTL do token.
  2. `SessionTokenService` implementa um formato proprietário (`base64(id:b64(email):exp).hmac`), não um JWT RFC 7519 — sem header de algoritmo explícito, sem `iss`, `aud`, `nbf`, `iat`, `jti`, sem separação entre access/refresh tokens e sem suporte a rotação de chaves (`kid`). (Embora o algoritmo seja fixo em `HmacSHA256` e use comparação em tempo constante `MessageDigest.isEqual`, o que previne confusão de algoritmo, faltam os controles de ciclo de vida.)
  3. `POST /api/auth/logout` apenas expira o cookie no navegador; o token assinado continua 100% válido no backend até expirar (24 horas), inclusive se foi copiado de `localStorage` ou interceptado.
  4. O payload do token carrega o e-mail do usuário em Base64 (decodificável por qualquer intermediário que observe o token).
- **Evidência observada:** `AuthResource.java:113-118` e `161-166` omitem `.secure(true)` e `.maxAge(...)`; `AuthResource.java:131-148` não registra revogação no banco/cache; `SessionTokenService.java:27-61` não verifica blacklist nem `jti`.
- **Cenário de exploração (descritivo):** Um token capturado em máquina compartilhada ou por XSS continua permitindo acesso total à conta por até 24 horas mesmo após o veterinário clicar em "Sair".
- **Impacto potencial:** Persistência de sessões comprometidas após logout e exposição de cookies em conexões não criptografadas.
- **Recomendação de correção:** Definir `.secure(true)` (configurável apenas como `false` em `%dev`/`%test`), `.httpOnly(true)`, `.sameSite(SameSite.LAX)` (ou `STRICT`) e `.maxAge(ttlSeconds)`; migrar para `quarkus-smallrye-jwt` (já presente no `pom.xml`) com `iss`, `aud`, `jti`, `iat`, `exp` e TTL curto (ex.: 15–60 min) ou sessões opacas armazenadas no PostgreSQL com revogação imediata no logout.
- **Teste de validação:** Fazer login, capturar o token, chamar `POST /api/auth/logout` e verificar que chamadas subsequentes a `GET /api/auth/me` com o token anterior retornam `401 Unauthorized`; inspecionar `Set-Cookie` confirmando `HttpOnly; Secure; SameSite=Lax; Max-Age=...`.

---

### `BV-SEC-009` — Configuração CORS Excessivamente Permissiva (`*` com Credenciais) e Chave Incompatível com Quarkus 4
- **Severidade:** **Alto** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `7.1` (`CVSS:4.0/AV:N/AC:L/AT:P/PR:N/UI:P/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/resources/application.properties:79-83`
- **Descrição técnica:** O arquivo configura `quarkus.http.cors=true` (propriedade ignorada pelo Quarkus 4, onde a chave correta é `quarkus.http.cors.enabled=true`), combinada com `quarkus.http.cors.origins=*` e `quarkus.http.cors.access-control-allow-credentials=true`. Quando habilitada corretamente no Quarkus, a reflexão de qualquer `Origin` com `Access-Control-Allow-Credentials: true` permite que qualquer site malicioso faça chamadas autenticadas com o cookie `BUSCAVET_SESSION` e leia dados privados do veterinário.
- **Evidência observada:** `application.properties:79-83` + warning real do Quarkus 4 no log de testes (`Unrecognized configuration property quarkus.http.cors`).
- **Cenário de exploração (descritivo):** Com CORS refletindo origens arbitrárias e credenciais ativas, uma página maliciosa visitada pelo veterinário autenticado pode executar `fetch(..., { credentials: "include" })` contra `/api/vet-portal/me/profile` e `/api/vet-portal/me/service-requests` e ler a resposta completa.
- **Impacto potencial:** Leitura e modificação cross-origin de dados autenticados (equivalente a bypass de Same-Origin Policy).
- **Recomendação de correção:** Substituir por `quarkus.http.cors.enabled=true` e restringir `quarkus.http.cors.origins=${BUSCAVET_CORS_ORIGINS:https://seu-dominio-oficial}` a uma lista explícita de origens confiáveis (nunca `*` com credenciais), limitando métodos e headers ao estritamente necessário.
- **Teste de validação:** Enviar requisição `OPTIONS`/GET com `Origin: https://evil.example` e verificar ausência de `Access-Control-Allow-Origin: https://evil.example` com `Access-Control-Allow-Credentials: true`.

---

### `BV-SEC-010` — Ausência de Rate Limiting e Proteção Contra Força Bruta / Abuso de APIs Públicas
- **Severidade:** **Alto** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `7.2` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:L/VA:H/SC:N/SI:N/SA:N`)
- **Localização:** `AuthResource.java:51-65`, `VetAccountResource.java:61-69`, `GeocodingResource.java:25-30`, `NominatimGeocodingAdapter.java:44-69`
- **Descrição técnica:** Não há nenhum mecanismo de rate limiting por IP ou conta (nem na aplicação nem em camada de filtro HTTP) sobre:
  - `POST /api/auth/login` e `POST /api/auth/register` (permite ataques de credential stuffing, força bruta de senhas de 6 caracteres e criação em massa de contas);
  - `POST /api/vet-portal/public/profiles/{id}/service-requests` (permite inundação ilimitada do banco de dados e poluição das métricas de atendimento);
  - `GET /api/geocoding/search` (encaminha cada consulta diretamente ao servidor público do Nominatim OSM, que impõe limite estrito de 1 req/s por IP — abuso externo pode causar banimento do IP do BuscaVet).
- **Evidência observada:** Busca em todo `src/main/java` mostra rate limiting apenas interno ao `OpenStreetMapVeterinaryAdapter` (que está desativado por padrão).
- **Cenário de exploração (descritivo):** Scripts automatizados testam combinações de credenciais contra `/api/auth/login`, inundam `/service-requests` com milhares de chamados falsos ou esgotam a cota de Nominatim via `/api/geocoding/search`.
- **Impacto potencial:** Comprometimento de contas com senhas fracas, degradação de banco de dados e indisponibilidade da busca de endereços.
- **Recomendação de correção:** Implementar rate limiting por IP/conta (ex.: Bucket4j / filtro Quarkus + limite no reverse proxy/WAF) em `/api/auth/*`, `/service-requests` e `/api/geocoding/search` (adicionando cache em memória para consultas repetidas ao Nominatim) e lockout progressivo em falhas de login.
- **Teste de validação:** Enviar rajada controlada acima do limite configurado contra `/api/auth/login` e `/api/geocoding/search` em ambiente de teste e confirmar retorno HTTP `429 Too Many Requests` com header `Retry-After`.

---

### `BV-SEC-011` — Ausência Total de Headers HTTP de Segurança e Proteção Contra Clickjacking / Cache de Dados Privados
- **Severidade:** **Alto** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `6.9` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:P/VC:L/VI:H/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/resources/application.properties` e `src/main/java/br/com/buscavet/interfaces/rest/` (ausência de filtro HTTP de resposta)
- **Descrição técnica:** A aplicação não configura nenhum dos headers HTTP essenciais de defesa em profundidade: `Content-Security-Policy` (incluindo `frame-ancestors 'none'`), `Strict-Transport-Security`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy` e `Cache-Control: no-store` em endpoints autenticados (`/api/auth/me`, `/api/vet-portal/me/*`).
- **Evidência observada:** Inspeção completa de `application.properties` e busca por filtros `ContainerResponseFilter` / headers em `src/main/java` confirmou zero headers de segurança configurados.
- **Cenário de exploração (descritivo):** Um atacante pode embutir `/vet-home.html` em um `<iframe>` invisível para induzir cliques em ações sensíveis como "Excluir perfil" ou "Aceitar chamado" (clickjacking), além de executar scripts arbitrários sem restrição de CSP quando combinados com `BV-SEC-003`.
- **Impacto potencial:** Amplificação de impacto de XSS, clickjacking em ações destrutivas e armazenamento em cache de dados privados em proxies/navegadores compartilhados.
- **Recomendação de correção:** Adicionar filtro global de headers HTTP (via `quarkus.http.header.*` ou `ContainerResponseFilter`) definindo CSP com `frame-ancestors 'none'`, `Strict-Transport-Security` (em HTTPS), `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy` (permitindo apenas `geolocation=(self)`), e `Cache-Control: no-store, private` para todas as rotas `/api/auth/*` e `/api/vet-portal/me/*`.
- **Teste de validação:** Inspecionar cabeçalhos das respostas de `/`, `/vet-home.html`, `/api/auth/me` e `/api/vet-portal/me/profile` em ambiente local/homologação validando todos os headers acima.

---

### `BV-SEC-012` — Swagger UI e OpenAPI Expostos Permanentemente em Produção
- **Severidade:** **Médio** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `5.3` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:N/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/resources/application.properties:14`
- **Descrição técnica:** `quarkus.swagger-ui.always-include=true` força a inclusão e exposição pública de `/q/swagger-ui` e `/q/openapi` no artefato de produção.
- **Evidência observada:** `application.properties:14` sem restrição de perfil (`%dev`).
- **Cenário de exploração (descritivo):** Atacantes consultam `/q/openapi` em produção para descobrir automaticamente todos os endpoints, esquemas de entrada e rotas administrativas/legadas desprotegidas (`/api/auth/oidc/exchange`, `/api/veterinarians`, `/api/establishments/reload`).
- **Impacto potencial:** Mapeamento automatizado imediato de toda a superfície de ataque da API (OWASP API9 — Improper Inventory Management).
- **Recomendação de correção:** Alterar para `%dev.quarkus.swagger-ui.always-include=true` e desabilitar Swagger UI / OpenAPI público em `%prod` (ou proteger com autenticação interna).
- **Teste de validação:** Build em modo `prod` e confirmação de HTTP `404` em `/q/swagger-ui` e `/q/openapi`.

---

### `BV-SEC-013` — Logs `DEBUG` de OIDC Ativos Permanentemente em Produção
- **Severidade:** **Médio** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `5.5` (`CVSS:4.0/AV:L/AC:L/AT:N/PR:L/UI:N/VC:M/VI:N/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/resources/application.properties:86-87`
- **Descrição técnica:** `quarkus.log.category."io.quarkus.oidc".level=DEBUG` e `io.quarkus.oidc.runtime=DEBUG` foram commitados diretamente no perfil padrão (`6bedb25`), afetando produção.
- **Evidência observada:** `application.properties:86-87`.
- **Cenário de exploração (descritivo):** Logs verbosos de OIDC em produção registram detalhes de negociação OAuth, redirecionamentos, headers e claims de usuários em sistemas de log compartilhados.
- **Impacto potencial:** Exposição inadvertida de metadados sensíveis de autenticação e aumento de volume/custo de logs.
- **Recomendação de correção:** Definir nível padrão `INFO` em produção, permitindo override controlado via variável de ambiente `${BUSCAVET_OIDC_LOG_LEVEL:INFO}` somente durante diagnósticos temporários.
- **Teste de validação:** Verificar configuração efetiva de log em `%prod` sem emissão de linhas `DEBUG` de `io.quarkus.oidc`.

---

### `BV-SEC-014` — Exposição Excessiva de Dados Pessoais e Ausência de Paginação em APIs Públicas
- **Severidade:** **Médio** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `5.9` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:N/VA:L/SC:N/SI:N/SA:N`)
- **Localização:** `VetAccountResource.java:42-59`, `VetAccountManagementService.java:34-54`, `VetProfileDtos.java:29-67`, `VetResource.java:40-50`
- **Descrição técnica:**
  1. Os endpoints públicos `GET /api/vet-portal/public/profiles` e `GET /api/vet-portal/public/profiles/{id}` retornam o mesmo DTO completo (`VetProfileResponse`) utilizado na área privada, incluindo `email`, `telefone`, `crmv` e coordenadas exatas (`latitude`, `longitude`) mesmo quando o profissional atua apenas a domicílio (`homeService=true`).
  2. Tanto `VetAccountManagementService#findPublicProfiles` (`profileRepository.findAll()`) quanto `VetService#findNearby` (`vetRepository.listAllVets()`) carregam todos os registros do banco em memória e retornam a coleção inteira sem paginação ou teto (`limit`).
- **Evidência observada:** `VetAccountManagementService.java:35` (`findAll()`), `VetService.java:38` (`listAllVets()`), reutilização de `VetProfileResponse` em `VetAccountResource.java:44-59`.
- **Cenário de exploração (descritivo):** Scraping automatizado coleta em uma única chamada a base inteira de e-mails, telefones, CRMVs e localizações residenciais de veterinários domiciliares; com o crescimento da base, chamadas sem `radiusKm` consomem memória e banda excessivas.
- **Impacto potencial:** Coleta em massa de dados pessoais (LGPD / OWASP API3 e API4) e degradação de performance.
- **Recomendação de correção:** Criar DTO público dedicado (`PublicVetProfileResponse`) expondo apenas os dados estritamente necessários ao mapa (ofuscando/arredondando coordenadas para profissionais exclusivamente domiciliares e separando e-mail de login do contato comercial público); impor paginação obrigatória (`page`, `size` com teto máximo ex.: `100`) e filtro espacial no banco.
- **Teste de validação:** Validar que `/api/vet-portal/public/profiles` respeita limite máximo por página e não expõe dados exclusivos do perfil privado.

---

### `BV-SEC-015` — Política de Senha Fraca, Enumeração de Usuários e Validação Insuficiente de Entradas no Portal
- **Severidade:** **Médio** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `5.8` (`CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:L/VA:L/SC:N/SI:N/SA:N`)
- **Localização:** `AuthService.java:42-55`, `VetAccountManagementService.java:109-162`, `VetAccountResource.java:115-125`
- **Descrição técnica:**
  1. **Senha fraca:** `AuthService.java:48` exige apenas 6 caracteres, sem validação de comprimento máximo (BCrypt trunca silenciosamente após 72 bytes) e sem validação de formato de e-mail.
  2. **Enumeração de usuários:** `AuthService.java:52-54` retorna mensagem explícita `"Já existe uma conta cadastrada com este e-mail"`.
  3. **Validação incompleta no perfil e solicitações:** `VetAccountManagementService#validateRequest` não valida intervalos geográficos (`latitude ∈ [-90, 90]`, `longitude ∈ [-180, 180]`), comprimentos máximos de strings (causando erro 500 por violação de coluna SQL), formato de e-mail/CRMV, quantidade máxima de especialidades/convênios/horários nas colunas JSON, nem tamanho dos campos de `CreateServiceRequestPayload`.
  4. **NullPointerException não tratado:** `VetAccountResource#updateStatus` (`line 124`) faz `body.get("status")` sem checar se `body == null` → HTTP 500.
- **Evidência observada:** Inspeção direta das linhas citadas em `AuthService.java`, `VetAccountManagementService.java` e `VetAccountResource.java`.
- **Cenário de exploração (descritivo):** Um atacante descobre quais e-mails possuem conta no BuscaVet via `/api/auth/register`, envia coordenadas inválidas (`latitude: 99999`) ou listas JSON gigantes em `insurances`/`especialidades` para inflar registros no PostgreSQL, ou envia corpo vazio no `PATCH` para gerar erros 500.
- **Impacto potencial:** Enumeração de base de usuários, corrupção lógica de coordenadas no mapa, crescimento descontrolado de colunas JSON e erros 500 evitáveis.
- **Recomendação de correção:** Exigir senha entre 10 e 72 caracteres com verificação de formato de e-mail; padronizar respostas de cadastro/verificação para evitar enumeração (com envio de e-mail de confirmação); aplicar Bean Validation (`jakarta.validation`) com `@Size`, `@Email`, `@DecimalMin/-90`, `@DecimalMax/90`, limites nas coleções e DTO tipado em vez de `Map<String, String>` no `PATCH`.
- **Teste de validação:** Testes JUnit verificando HTTP `400` para senha < 10 chars, senha > 72 bytes, latitude `95.0`, lista com > 30 convênios e `PATCH` com corpo `null`.

---

### `BV-SEC-016` — Ausência de Subresource Integrity (SRI) em Dependências Carregadas de CDN Terceiro (`unpkg.com`)
- **Severidade:** **Médio** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `6.3` (`CVSS:4.0/AV:N/AC:H/AT:P/PR:N/UI:P/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/resources/META-INF/resources/index.html:39-41`, `src/main/resources/META-INF/resources/vet-home.html:12-14`, `scripts/geo_calibration/audit_exporter.py:251-252`
- **Descrição técnica:** O frontend carrega `maplibre-gl@5.3.0` (CSS e JS) diretamente de `https://unpkg.com` sem `integrity="sha384-..."` e sem `crossorigin="anonymous"`.
- **Evidência observada:** `<script src="https://unpkg.com/maplibre-gl@5.3.0/dist/maplibre-gl.js"></script>` em `index.html:41` e `vet-home.html:14`.
- **Cenário de exploração (descritivo):** Um comprometimento do CDN terceiro (`unpkg.com`) ou adulteração do arquivo servido executaria código arbitrário no contexto de todas as páginas, inclusive na `Vet Home` autenticada.
- **Impacto potencial:** Comprometimento da cadeia de suprimentos frontend (OWASP A08 — Software and Data Integrity Failures).
- **Recomendação de correção:** Adicionar hashes SRI (`integrity="sha384-..."` + `crossorigin="anonymous"`) ou hospedar os arquivos versionados localmente em `META-INF/resources/assets/vendor/maplibre-gl/` (eliminando também dependência de disponibilidade do `unpkg.com`).
- **Teste de validação:** Verificar presença de `integrity` e `crossorigin` (ou carga 100% local) e confirmar funcionamento sob CSP sem fontes externas desnecessárias.

---

### `BV-SEC-017` — Falta de Validação de Protocolo em URLs Externas (`est.website`) no Frontend
- **Severidade:** **Médio** | **Confiança:** Risco Potencial / Indício | **CVSS v4.0 (ref.):** `5.4` (`CVSS:4.0/AV:N/AC:H/AT:P/PR:N/UI:A/VC:L/VI:L/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `src/main/resources/META-INF/resources/js/ui/VeterinarianProfileView.js:97-99, 133-135, 238-245`
- **Descrição técnica:** O campo `est.website` proveniente da base OSM/CSV é atribuído diretamente a `link.href = href` sem validação explícita de que o esquema seja exclusivamente `http:` ou `https:`.
- **Evidência observada:** `VeterinarianProfileView.js:98` (`this.actionLink(..., est.website, ...)`), `line 134` (`this.linkRow(..., est.website, est.website, true)`), `line 240` (`link.href = href`).
- **Cenário de exploração (descritivo):** Se uma atualização futura do OpenStreetMap ou do CSV importar uma tag `website` contendo esquema `javascript:` ou `data:`, o clique do usuário no link da ficha do estabelecimento executaria código no navegador.
- **Impacto potencial:** XSS acionado por clique a partir de dados de terceiros (OSM).
- **Recomendação de correção:** Validar `new URL(rawUrl)` no backend (durante importação/DTO) e no frontend (`sanitizeHttpUrl`), permitindo apenas protocolos `http:` e `https:`.
- **Teste de validação:** Testar renderização de ficha com `website` contendo `javascript:` e confirmar que o link não é renderizado como `href` clicável.

---

### `BV-SEC-018` — Pipeline Docker Não Reprodutível (`git clone` Mutável, `-DskipTests`, Imagem Sem Digest)
- **Severidade:** **Médio** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `5.7` (`CVSS:4.0/AV:N/AC:H/AT:P/PR:L/UI:N/VC:N/VI:H/VA:L/SC:N/SI:N/SA:N`)
- **Localização:** `Dockerfile:2, 6, 9, 12, 15`
- **Descrição técnica:**
  1. `RUN git clone https://github.com/LeynnerRoque/buscavet.git .` (`line 9`) ignora o contexto local/commit exato do build e clona o `HEAD` mutável do repositório remoto, quebrando reprodutibilidade e rastreabilidade.
  2. `RUN mvn clean package -DskipTests` (`line 12`) ignora toda a suíte de testes durante o empacotamento de produção.
  3. `FROM maven:3.9.6-eclipse-temurin-21` e `FROM eclipse-temurin:21-jre` não possuem pinagem por digest SHA-256.
  4. `apt-get update && apt-get install -y git` sem `--no-install-recommends` nem limpeza de cache (embora fique apenas no estágio builder).
- **Evidência observada:** `Dockerfile:1-29`.
- **Cenário de exploração (descritivo):** Um deploy disparado a partir de uma tag ou branch específico constrói inadvertidamente código mais recente (ou não revisado) da `main`, sem executar testes automatizados.
- **Impacto potencial:** Quebra de integridade de build/deploy e risco na cadeia de suprimentos (OWASP A08).
- **Recomendação de correção:** Substituir `git clone` por `COPY . /project` (com `.dockerignore` adequado), remover `-DskipTests` (ou executar testes obrigatoriamente antes do push da imagem) e pinar imagens base por digest SHA-256.
- **Teste de validação:** Construir a imagem Docker offline/sem rede na etapa de cópia de código e confirmar que o artefato corresponde exatamente ao commit local auditado.

---

### `BV-SEC-019` — Risco de CSV/Formula Injection na Base Nacional e DOM XSS no Visualizador Interno de Auditoria
- **Severidade:** **Médio** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `5.3` (`CVSS:4.0/AV:L/AC:L/AT:P/PR:N/UI:A/VC:L/VI:L/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `data/national/buscavet_estabelecimentos.csv`, `scripts/build_national_dataset.py`, `scripts/geo_calibration/calibration_engine.py`, `scripts/geo_calibration/audit_exporter.py:424-467`
- **Descrição técnica:**
  1. **CSV Formula Injection:** Varredura na base nacional real encontrou **30 nomes** e **1 e-mail** iniciando com `+` ou `@` (ex.: `+VET Saude Clinica Veterinaria`, `@animal.com`), sem neutralização ao exportar para CSV/Excel. Embora hoje sejam nomes legítimos da RFB, registros futuros importados do OpenStreetMap (editável publicamente) podem conter fórmulas (`=HYPERLINK(...)`, `=WEBSERVICE(...)`).
  2. **DOM XSS na ferramenta interna de auditoria:** `audit_exporter.py:424-467` monta o inspetor e a lista de casos em `audit_viewer.html` usando `.innerHTML` com `p.nome`, `p.endereco` e `p.decision_reason` sem escape HTML.
- **Evidência observada:** Contagem direta no CSV nacional (`30` nomes + `1` e-mail com prefixo `+`/`@`) e linhas `424-467` de `audit_exporter.py`.
- **Cenário de exploração (descritivo):** Um contribuidor malicioso insere uma fórmula ou tag HTML em um objeto `amenity=veterinary` no OpenStreetMap Brasil; após reextração, a abertura da planilha de auditoria no Excel ou do `audit_viewer.html` no navegador do analista aciona a carga útil.
- **Impacto potencial:** Execução de script/fórmula no ambiente interno de auditoria do time de engenharia/dados.
- **Recomendação de correção:** Escapar caracteres HTML em `audit_viewer.html` (ou construir nós via `textContent`); aplicar prefixo de neutralização (`'`) em exportações voltadas ao Excel (`.xlsx` e `audit_base.csv`) para valores iniciados por `=`, `+`, `-`, `@`, `\t`, `\r` (mantendo o CSV consumido pela API Java limpo ou removendo o escape no parser).
- **Teste de validação:** Gerar `audit_viewer.html` e relatórios com nomes sintéticos contendo `<img ...>` e `=1+1` e confirmar neutralização segura.

---

### `BV-SEC-020` — Controle de Autorização Manual (Fail-Open) nos Recursos REST Autenticados
- **Severidade:** **Baixo** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `3.8` (`CVSS:4.0/AV:N/AC:H/AT:P/PR:N/UI:N/VC:L/VI:L/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `VetAccountResource.java:71-139` e `AuthResource.java:122-158`
- **Descrição técnica:** A verificação de autenticação é feita manualmente dentro de cada método via `requireAccount(authorization, cookieToken)` em vez de usar o pipeline declarativo do Quarkus Security (`HttpAuthenticationMechanism` + `@Authenticated` / `@RolesAllowed` em nível de classe).
- **Evidência observada:** Nenhum método de `VetAccountResource` possui anotações de segurança declarativas; apenas os dois callbacks OIDC em `AuthResource` usam `@Authenticated`.
- **Impacto potencial:** Alta probabilidade de regressão futura caso um novo endpoint privado seja adicionado esquecendo a chamada manual a `requireAccount(...)` (como ocorreu em `/api/auth/oidc/exchange` e `/api/establishments/reload`).
- **Recomendação de correção:** Implementar `HttpAuthenticationMechanism` (ou usar `quarkus-smallrye-jwt`) integrado ao `SecurityIdentity` do Quarkus e aplicar `@Authenticated` / `@RolesAllowed` declarativamente nas classes/rotas privadas.
- **Teste de validação:** Verificar que todos os endpoints em `/api/vet-portal/me/*` falham fechados (`401`) pelo mecanismo de segurança antes de entrar no método do recurso.

---

### `BV-SEC-021` — Ausência de Foreign Keys no Banco e `schema-management.strategy=update` em Produção
- **Severidade:** **Baixo** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `3.7` (`CVSS:4.0/AV:L/AC:H/AT:P/PR:L/UI:N/VC:N/VI:L/VA:L/SC:N/SI:N/SA:N`)
- **Localização:** `VetProfileEntity.java:21-22`, `ServiceRequestEntity.java:19-20`, `application.properties:6`
- **Descrição técnica:** `vet_profiles.account_id` e `vet_service_requests.vet_profile_id` são armazenados como `Long` simples sem chaves estrangeiras (`FOREIGN KEY`) nem exclusão em cascata. Ao excluir um perfil (`deleteByAccountId`), as solicitações em `vet_service_requests` ficam órfãs. Além disso, `quarkus.hibernate-orm.schema-management.strategy=update` em produção permite alterações automáticas de DDL não auditadas e exige privilégios DDL para o usuário da aplicação no PostgreSQL.
- **Evidência observada:** `VetProfileEntity.java`, `ServiceRequestEntity.java` e `application.properties:6`.
- **Impacto potencial:** Dados pessoais órfãos após exclusão de perfil (dificultando conformidade LGPD) e necessidade de usuário PostgreSQL com privilégios elevados (DDL) em runtime.
- **Recomendação de correção:** Adotar Flyway/Liquibase com `strategy=validate` em produção, criar FKs com `ON DELETE CASCADE` (ou exclusão transacional explícita das solicitações ao remover o perfil) e usar usuário PostgreSQL de menor privilégio (apenas `SELECT/INSERT/UPDATE/DELETE`) em runtime.
- **Teste de validação:** Excluir um perfil com solicitações associadas e confirmar remoção consistente das solicitações vinculadas.

---

### `BV-SEC-022` — Ausência de Scanners de Segurança no CI/CD e Dependências Desnecessárias no Runtime
- **Severidade:** **Baixo** | **Confiança:** Confirmada | **CVSS v4.0 (ref.):** `3.1` (`CVSS:4.0/AV:N/AC:H/AT:P/PR:N/UI:N/VC:N/VI:L/VA:N/SC:N/SI:N/SA:N`)
- **Localização:** `.github/workflows/ci.yml` e `pom.xml:51-75`
- **Descrição técnica:**
  1. `quarkus-jdbc-h2` está no escopo `compile` (incluído no artefato de produção), quando só é necessário em `test`/`dev`.
  2. `quarkus-smallrye-jwt` e `quarkus-smallrye-jwt-build` estão declarados no `pom.xml` mas não são utilizados pelo `SessionTokenService` atual, aumentando desnecessariamente a superfície de dependências.
  3. O workflow `.github/workflows/ci.yml` executa apenas `./mvnw verify -B`, sem verificação de CVEs em dependências (Trivy/OWASP Dependency-Check), SAST (Semgrep/CodeQL) ou varredura de segredos (Gitleaks).
- **Evidência observada:** `pom.xml:51-75` e `.github/workflows/ci.yml:1-25`.
- **Recomendação de correção:** Mover `quarkus-jdbc-h2` para `<scope>test</scope>` (ou perfil dev), adotar de fato `quarkus-smallrye-jwt` ou remover a dependência não utilizada, e incluir Trivy/Dependency-Check + Gitleaks + testes de segurança no CI.
- **Teste de validação:** Verificar árvore de dependências de produção (`./mvnw dependency:tree -Dscope=runtime`) sem `h2` e execução dos checks no GitHub Actions.

---

### `BV-SEC-023` — Controles Positivos Verificados (Informativo)
- **Severidade:** **Informativo** | **Confiança:** Confirmada
- **Evidências observadas:**
  - **SQL Injection:** todas as consultas em `JpaVetRepositories.java`, `JpaVetRepository.java`, `JpaSpecialtyRepository.java` e `JpaVeterinaryEstablishmentRepository.java` utilizam parâmetros posicionais (`?1`, `?2`) ou nomeados (`:south`, `:north`, `:west`, `:east`), bem como `migrate_csv_to_postgres.py` usa placeholders `%(col)s`. Nenhuma concatenação insegura de SQL foi identificada.
  - **SSRF:** `NominatimGeocodingAdapter.java:45-46` fixa o endpoint `https://nominatim.openstreetmap.org/search`, limita `query` a 200 caracteres e aplica `URLEncoder.encode`; `OpenStreetMapVeterinaryAdapter.java` formata apenas doubles validados por `GeoBounds`.
  - **BOLA parcial em `/api/vet-portal/me/*`:** os métodos de perfil e status de solicitação derivam o dono pelo `accountId` do token e validam `findByIdAndVetProfileId(requestId, profile.id())` (porém a proteção efetiva depende de corrigir `BV-SEC-001` e `BV-SEC-002`).
  - **Container non-root:** `Dockerfile:27` executa o runtime como `USER 185`.
  - **Segredos no Git:** nenhum arquivo `.env`, `.pem`, `.key` ou credencial real de banco/Google/Microsoft foi encontrado no repositório ou no histórico Git (exceto o fallback público documentado em `BV-SEC-002`).
  - **Calibração geográfica:** preserva `latitude_original`/`longitude_original`, valida coordenadas no Brasil, opera em modo simulação por padrão e possui rollback com verificação SHA-256.

---

### `BV-SEC-024` — Limitações de Testes Dinâmicos e Ferramentas Externas (Informativo)
- **Severidade:** **Informativo** | **Confiança:** Confirmada
- **Descrição:** Ferramentas automatizadas externas (`semgrep`, `trivy`, `gitleaks`, `zap.sh`, `dependency-check`) não estavam instaladas localmente e não foram instaladas sem autorização. Testes dinâmicos (DAST) contra produção e auditoria de infraestrutura do provedor de hospedagem (Render / PostgreSQL gerenciado / TLS / firewall) estão fora do escopo executado e permanecem pendentes de verificação complementar.

---

## E. Matriz OWASP

### 1. OWASP Top 10 — Web Application Security (2021)

| Categoria | Status | Achados Relacionados | Justificativa Técnica |
| :--- | :--- | :--- | :--- |
| **A01 — Broken Access Control** | **VULNERÁVEL (Crítico)** | `BV-SEC-001`, `BV-SEC-004`, `BV-SEC-005`, `BV-SEC-009`, `BV-SEC-020` | Escrita/exclusão pública em `/api/veterinarians`, reload administrativo sem auth, bypass de autenticação via `/api/auth/oidc/exchange` e CORS `*` + credenciais. |
| **A02 — Cryptographic Failures** | **VULNERÁVEL (Crítico)** | `BV-SEC-002`, `BV-SEC-006`, `BV-SEC-008` | Chave HMAC padrão pública no Git, cookie de sessão sem `Secure`, senhas/hashes em logs. *(BCrypt usado corretamente no hash, custo 10.)* |
| **A03 — Injection** | **VULNERÁVEL (Crítico)** | `BV-SEC-003`, `BV-SEC-017`, `BV-SEC-019` | Stored XSS comprovado em `vet-home.js` via `innerHTML` sem sanitização; CSV Formula Injection e XSS em `audit_viewer.html`. *(Sem SQL Injection no backend.)* |
| **A04 — Insecure Design** | **VULNERÁVEL (Alto)** | `BV-SEC-001`, `BV-SEC-007`, `BV-SEC-010`, `BV-SEC-015`, `BV-SEC-020` | Fluxo `/oidc/exchange` sem confiança verificável, vínculo OIDC sem verificação de e-mail, ausência de rate limiting e autorização fail-open. |
| **A05 — Security Misconfiguration** | **VULNERÁVEL (Alto)** | `BV-SEC-007`, `BV-SEC-009`, `BV-SEC-011`, `BV-SEC-012`, `BV-SEC-013`, `BV-SEC-021` | 18 propriedades OIDC inválidas no Quarkus 4, CORS inválido/permissivo, ausência total de headers de segurança, Swagger UI e DEBUG OIDC ativos em produção. |
| **A06 — Vulnerable and Outdated Components** | **NÃO VERIFICADO COMPLETAMENTE (Baixo/Indício)** | `BV-SEC-016`, `BV-SEC-022`, `BV-SEC-024` | Stack principal atual (Quarkus `4.0.1`, Java 21, MapLibre `5.3.0`), mas sem scanner SCA (Trivy/Dependency-Check) no CI e com `h2` no runtime. |
| **A07 — Identification and Authentication Failures** | **VULNERÁVEL (Crítico)** | `BV-SEC-001`, `BV-SEC-002`, `BV-SEC-007`, `BV-SEC-008`, `BV-SEC-010`, `BV-SEC-015` | Account takeover em `/oidc/exchange`, segredo default público, logout sem revogação, senha mínima de 6 chars, enumeração de contas e ausência de rate limit. |
| **A08 — Software and Data Integrity Failures** | **VULNERÁVEL (Médio)** | `BV-SEC-016`, `BV-SEC-018` | Scripts MapLibre carregados de `unpkg.com` sem SRI; `Dockerfile` faz `git clone` de HEAD mutável e pula testes (`-DskipTests`). |
| **A09 — Security Logging and Monitoring Failures** | **VULNERÁVEL (Alto)** | `BV-SEC-006`, `BV-SEC-013` | Logs expõem senha em texto puro e hash BCrypt (`AuthService`), DEBUG OIDC em produção e ausência de trilha estruturada de auditoria para eventos críticos (ex.: falhas repetidas de login, exclusão de perfil). |
| **A10 — Server-Side Request Forgery (SSRF)** | **SEM EVIDÊNCIA DE VULNERABILIDADE DIRETA** | `BV-SEC-010`, `BV-SEC-023` | Endpoints externos (`Nominatim`, `Overpass`) são fixos/configurados no servidor com parâmetros sanitizados/numéricos; risco residual limitado a abuso de taxa no proxy Nominatim (`BV-SEC-010`). |

### 2. OWASP API Security Top 10 (2023)

| Categoria | Status | Achados | Justificativa |
| :--- | :--- | :--- | :--- |
| **API1 — Broken Object Level Authorization (BOLA)** | **PARCIALMENTE MITIGADO / CONTORNÁVEL** | `BV-SEC-001`, `BV-SEC-002`, `BV-SEC-004` | `/api/vet-portal/me/*` filtra por `accountId`/`profile.id`, mas `/api/veterinarians/{id}` (`PUT`/`DELETE`) não tem autorização alguma e `/api/auth/oidc/exchange` permite assumir qualquer `accountId`. |
| **API2 — Broken Authentication** | **VULNERÁVEL (Crítico)** | `BV-SEC-001`, `BV-SEC-002`, `BV-SEC-007`, `BV-SEC-008`, `BV-SEC-010`, `BV-SEC-015` | Troca OIDC sem autenticação, segredo default público, OIDC quebrado, logout sem revogação, sem brute-force protection. |
| **API3 — Broken Object Property Level Authorization** | **VULNERÁVEL (Médio)** | `BV-SEC-014`, `BV-SEC-015` | DTO privado reutilizado em endpoints públicos (`/public/profiles`) expondo dados pessoais; validação ausente de propriedades/listas no `PUT /me/profile`. |
| **API4 — Unrestricted Resource Consumption** | **VULNERÁVEL (Alto)** | `BV-SEC-005`, `BV-SEC-010`, `BV-SEC-014`, `BV-SEC-015` | Sem rate limit em login/chamados/Nominatim, `POST /reload` aberto, `findAll()`/`listAllVets()` sem paginação, listas JSON sem teto. |
| **API5 — Broken Function Level Authorization (BFLA)** | **VULNERÁVEL (Crítico)** | `BV-SEC-004`, `BV-SEC-005`, `BV-SEC-020` | Endpoints administrativos/escrita (`/api/establishments/reload`, `POST/PUT/DELETE /api/veterinarians`) sem autenticação/roles. |
| **API6 — Unrestricted Access to Sensitive Business Flows** | **VULNERÁVEL (Alto)** | `BV-SEC-003`, `BV-SEC-010` | Criação pública irrestrita de contas e de solicitações de atendimento (spam + manipulação artificial das métricas/ganhos na Vet Home). |
| **API7 — Server Side Request Forgery** | **MITIGADO (Com ressalva de taxa)** | `BV-SEC-010`, `BV-SEC-023` | URLs externas não são controladas pelo usuário; necessário rate limit no proxy Nominatim. |
| **API8 — Security Misconfiguration** | **VULNERÁVEL (Alto)** | `BV-SEC-007`, `BV-SEC-009`, `BV-SEC-011`, `BV-SEC-012`, `BV-SEC-013` | CORS permissivo/inválido, OIDC inválido no Quarkus 4, falta de headers HTTP, Swagger UI e DEBUG em produção. |
| **API9 — Improper Inventory Management** | **VULNERÁVEL (Crítico)** | `BV-SEC-001`, `BV-SEC-004`, `BV-SEC-012` | Endpoints legados (`/api/veterinarians`) e rota provisória (`/api/auth/oidc/exchange`) expostos publicamente e documentados no Swagger de produção. |
| **API10 — Unsafe Consumption of APIs** | **RISCO MÉDIO** | `BV-SEC-017`, `BV-SEC-019` | Dados do OpenStreetMap (`website`, `name`) consumidos sem validação de protocolo HTTP(S) no frontend nem neutralização de fórmulas em planilhas. |

---

## F. Análise Exclusiva de Autenticação e Autorização

1. **Cadastro e Login Local (`AuthService.java`):**
   - BCrypt utilizado via `BcryptUtil.bcryptHash` (custo padrão 10 — aceitável como piso, recomendável 12 ou Argon2id).
   - Falhas graves: senha mínima de apenas 6 caracteres, ausência de teto de 72 bytes, sem validação regex de e-mail, sem verificação de e-mail, sem fluxo seguro de redefinição de senha, enumeração explícita de e-mail já cadastrado, sem rate limiting e vazamento de senha/hash em logs (`lines 44, 66`).
2. **Tokens de Sessão (`SessionTokenService.java`):**
   - **Não é JWT padrão (RFC 7519):** gera token customizado `b64(accountId:b64(email):exp).hmacSha256`.
   - Pontos positivos: algoritmo fixo (`HmacSHA256` — sem confusão `alg: none`/RS256→HS256) e verificação em tempo constante (`MessageDigest.isEqual`).
   - Falhas críticas/altas: segredo padrão público no Git (`application.properties:36`), ausência de `iss`/`aud`/`nbf`/`jti`, ausência de rotação de chaves, exposição do e-mail no payload e **impossibilidade de revogação no logout** (token válido por 24h após `POST /api/auth/logout`).
   - **Armazenamento no Frontend:** `main.js:497` grava o token em `localStorage` (`buscavet:auth-token`), tornando-o imediatamente acessível via XSS (`BV-SEC-003`).
3. **Cookies (`AuthResource.java`):**
   - `BUSCAVET_SESSION` possui `HttpOnly=true`, `Path=/`, `SameSite=LAX`, mas **omite `Secure=true`** e **omite `Max-Age`**.
   - Embora `SameSite=LAX` atenue CSRF em `POST` simples, a ausência de `Secure` + CORS inseguro (`BV-SEC-009`) + presença simultânea em `localStorage` comprometem o modelo de sessão.
4. **OAuth 2.0 / OpenID Connect (`AuthResource.java`, `application.properties`):**
   - Quando configurado corretamente no Quarkus OIDC, o framework gerencia `state`, `nonce`, validação de assinatura JWKS, `iss`, `aud` e redirect URI. **Porém, no estado atual da `main`, todas as 18 propriedades `quarkus.oidc.named.*` são ignoradas pelo Quarkus 4**, desativando a proteção na prática.
   - O endpoint paralelo `POST /api/auth/oidc/exchange` contorna todo o protocolo OAuth/OIDC (`BV-SEC-001`).
   - `loginWithOidc` não exige `email_verified=true` nem bloqueia vínculo automático com contas `EMAIL` não verificadas (`BV-SEC-007`).
5. **Autorização e Controle de Acesso (`VetAccountResource.java`, `VetResource.java`, `VeterinaryEstablishmentResource.java`):**
   - No portal autenticado (`/api/vet-portal/me/*`), a propriedade é corretamente vinculada ao `accountId` do token (evitando IDOR direto sobre solicitações de terceiros via `findByIdAndVetProfileId`).
   - Contudo, a combinação de `BV-SEC-001` + `BV-SEC-002` + `BV-SEC-003` + `BV-SEC-004` + `BV-SEC-005` quebra completamente a barreira de controle de acesso da aplicação como um todo.

---

## G. Análise de Dados e Privacidade (LGPD)

1. **Dados Públicos da Base Nacional (`buscavet_estabelecimentos.csv`):**
   - Provenientes de fontes públicas oficiais (Dados Abertos CNPJ da Receita Federal — Decreto nº 8.777/2016, IBGE CNEFE 2022 e OpenStreetMap ODbL 1.0). A separação arquitetural entre o CSV público em memória e o banco transacional de contas (`vet_accounts`, `vet_profiles`, `vet_service_requests`) está bem estruturada.
2. **Dados Pessoais de Veterinários e Tutores (Alto Risco Atual):**
   - **Veterinários:** e-mail, telefone/WhatsApp, CRMV, nome completo e coordenadas exatas estão expostos sem paginação em `/api/vet-portal/public/profiles` e `/api/veterinarians`, inclusive para profissionais que atendem em domicílio (`homeService=true`), onde a coordenada cadastrada pode revelar endereço residencial.
   - **Tutores (clientes finais):** `vet_service_requests` armazena nome do tutor, nome/espécie do pet, convênio e observações clínicas (`notes`). Devido a `BV-SEC-001` e `BV-SEC-002`, esses dados privados podem ser acessados indevidamente por terceiros; e devido a `BV-SEC-021`, permanecem órfãos no banco mesmo após o veterinário excluir seu perfil.
   - **Credenciais em logs:** `AuthService.java:44,66` registra senha em texto puro e hash BCrypt em logs (`BV-SEC-006`).
   - **Recomendações LGPD:** separação estrita de DTO público vs privado, consentimento e política de retenção/exclusão em cascata de solicitações, mascaramento de logs e remoção de credenciais/PII de payloads de token.

---

## H. Plano de Correção Priorizado

O plano detalhado com esforço estimado, responsáveis técnicos e dependências está em [`SECURITY_REMEDIATION_PLAN.md`](./SECURITY_REMEDIATION_PLAN.md). Resumo executivo:

- **P0 — Correção Imediata (Bloqueadores de Produção — 1 a 2 dias):**
  - Remover `POST /api/auth/oidc/exchange` (`BV-SEC-001`);
  - Eliminar fallback hardcoded de `buscavet.auth.jwt-secret` em produção (`BV-SEC-002`);
  - Eliminar `innerHTML` inseguro em `vet-home.js` e remover token de `localStorage` (`BV-SEC-003`);
  - Proteger ou desativar `POST/PUT/DELETE /api/veterinarians` (`BV-SEC-004`) e `POST /api/establishments/reload` (`BV-SEC-005`);
  - Remover senha/hash dos logs em `AuthService.java` (`BV-SEC-006`).
- **P1 — Alta Prioridade (Pré-Lançamento — 2 a 4 dias):**
  - Corrigir configuração Quarkus 4 OIDC (`quarkus.oidc.google.*`/`microsoft.*`) + exigir `email_verified` + PKCE (`BV-SEC-007`);
  - Adicionar `Secure`/`Max-Age` no cookie + revogação real de sessão no logout (`BV-SEC-008`);
  - Corrigir CORS (`quarkus.http.cors.enabled=true`, origens explícitas) (`BV-SEC-009`);
  - Implementar rate limiting e cache Nominatim (`BV-SEC-010`);
  - Adicionar filtro global de headers HTTP de segurança (CSP, HSTS, `frame-ancestors`, `Cache-Control: no-store`) (`BV-SEC-011`).
- **P2 — Prioridade Intermediária (1 semana):**
  - Desabilitar Swagger UI/OpenAPI e `DEBUG` OIDC em produção (`BV-SEC-012`, `BV-SEC-013`);
  - Separar DTO público/privado e paginar listagens (`BV-SEC-014`);
  - Reforçar política de senha, eliminar enumeração e adicionar Bean Validation (`BV-SEC-015`);
  - Adicionar SRI ou hospedagem local do MapLibre (`BV-SEC-016`), validar protocolo `http(s)` em `website` (`BV-SEC-017`), corrigir `Dockerfile` (`BV-SEC-018`) e neutralizar CSV/DOM XSS na auditoria (`BV-SEC-019`).
- **P3 — Melhorias Preventivas (Contínuo):**
  - Migrar para autorização declarativa Quarkus Security (`BV-SEC-020`), Flyway/Liquibase + Foreign Keys (`BV-SEC-021`), limpeza do `pom.xml` + Trivy/Semgrep/Gitleaks no CI (`BV-SEC-022`).

---

## I. Testes de Regressão

A checklist executável completa de validação pós-correção (autenticação, autorização, XSS, headers, OIDC, validação de entrada, banco e infraestrutura) encontra-se em [`SECURITY_TEST_CHECKLIST.md`](./SECURITY_TEST_CHECKLIST.md).

---

## J. Parecer Final

### Parecer da Linha de Base (`main` @ `6bedb25`)
> ### **Classificação (Baseline): NÃO RECOMENDADA PARA DISPONIBILIZAÇÃO PÚBLICA**

**Justificativa objetiva:** No estado original (`commit 6bedb25`), a aplicação possuía **4 vulnerabilidades Críticas comprovadas** (`BV-SEC-001` a `BV-SEC-004`) e **7 vulnerabilidades Altas comprovadas** (`BV-SEC-005` a `BV-SEC-011`) que permitiam tomada de qualquer conta de veterinário em uma única requisição HTTP, execução de Stored XSS na Vet Home com roubo de token, modificação/exclusão não autenticada de registros no banco, DoS por recarga irrestrita do CSV nacional e vazamento de senhas em logs.

### Parecer Pós-Remediação (`fix/security-hardening` — 2026-12-11)
> ### **Classificação Atualizada: DISPONIBILIZAÇÃO CONDICIONADA À CONFIGURAÇÃO DE SEGREDOS EM PRODUÇÃO E VALIDAÇÃO E2E OIDC/DAST**

Na cadeia `fix/security-hardening` → `dev` → `main` → `prod`, todos os **4 achados Críticos (P0)**, **7 achados Altos (P1)** e **8 achados Médios (P2)** foram corrigidos/mitigados e validados nas 4 branches com **50/50 testes automatizados aprovados** (`35/35` Java/Quarkus + `15/15` Python + `22 JS / 3 JSON / 2 HTML` frontend), sem regressões funcionais e sem alteração da base nacional CSV ou da calibração geográfica. Ver detalhes em [`SECURITY_FINAL_INTEGRATION_REPORT.md`](./SECURITY_FINAL_INTEGRATION_REPORT.md), [`SECURITY_BRANCH_INTEGRATION.md`](./SECURITY_BRANCH_INTEGRATION.md), [`SECURITY_FIXES_CHANGELOG.md`](./SECURITY_FIXES_CHANGELOG.md) e [`SECURITY_VALIDATION_REPORT.md`](./SECURITY_VALIDATION_REPORT.md).
