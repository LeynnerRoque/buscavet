# Resultados dos Testes e Evidências de Auditoria de Segurança — BuscaVet

- **Data:** 2026-12-28
- **Ambiente:** Local isolado (Windows, Java 21, Quarkus 4.0.1, H2 em memória, Node.js, Chrome DevTools E2E)
- **Branch auditada:** `feat/vet-specialties-pricing-adjustments` (`29d72a1`)

---

## 1. Resumo das Execuções Automatizadas e Varreduras

| Verificação | Ferramenta / Comando | Resultado | Escopo |
|---|---|---|---|
| **Suíte de Integração e Segurança Backend** | `.\mvnw.cmd test` | **47 / 47 PASS** (0 falhas, 0 erros) | Autenticação, OIDC JWKS, Rate Limit, Revogação/CORS, Tutor/Pets, Ciclo de Atendimentos, Chat/Privacidade, Especialidades/Preços/Acréscimos |
| **Suíte de Testes Frontend** | `node --test src/test/js/*.test.mjs` | **7 / 7 PASS** | Isolamento multicontas do chat flutuante, bfcache, tratamento 401/403/502, validação de especialidades/preços/cálculo financeiro e paridade i18n |
| **Validação de Sintaxe JS** | `node --check` (todos os `.js`) | **PASS** | 100% dos módulos ES em `META-INF/resources/js/` |
| **E2E Visual em Navegador Real** | Chrome DevTools (`localhost:8081`) | **5 / 5 PASS** | Cadastro Vet/Tutor, especialidades livres, preços, wizard, múltiplos acréscimos, bloqueio de conclusão, notificações, fechamento imutável (0 erros JS, 0 HTTP 500) |
| **Varredura Estática de XSS Sinks / Storage** | Regex em `META-INF/resources/**/*.{js,html}` | **Executada** | 0 sinks `innerHTML` com dados dinâmicos; confirmado `localStorage.setItem(TOKEN_KEY)` (`BV-AUD-008`) e CDN `unpkg.com` sem SRI (`BV-AUD-013`) |
| **Varredura Estática de Segredos** | Regex em `src/`, `scripts/`, `.github/` | **Executada** | Nenhum segredo real de produção commitado; confirmado fallback hardcoded `buscavet.auth.jwt-secret` em `application.properties:56` (`BV-AUD-001`) |
| **Varredura Estática de Logs com PII** | Regex em `src/main/java/**/*.java` | **Executada** | Zero senhas/tokens em logs; confirmados 2 logs com e-mail em claro (`SmtpEmailSenderAdapter:83`, `EmailOutboxWorker:60` — `BV-AUD-016`) |
| **Varredura Estática de SQL/JPQL** | Inspeção de `createQuery`/`createNativeQuery`/Python | **Executada** | 100% das queries parametrizadas; zero SQL/JPQL Injection encontrado |
| **Scanners Externos (SAST/SCA/DAST)** | `trivy`, `semgrep`, `gitleaks`, `osv-scanner`, `OWASP ZAP` | **NÃO EXECUTADOS** | Binários não instalados no host local (explicitado nas limitações) |

---

## 2. Matriz dos 15 Cenários Mínimos de Segurança (Seção 13)

| # | Cenário | Método de Validação | Resultado | Evidência / Observação |
|---:|---|---|---|---|
| 1 | **Acesso sem autenticação a endpoint privado** | Testado (REST Assured) + Inspecionado | **PARCIAL — FALHAS ENCONTRADAS** | Rotas novas (`/api/tutor/*`, `/api/vet-portal/me/*`, `/api/service-requests/*`, `/api/notifications/*`) retornam `401`. **Falha:** `/api/veterinarians` (`POST/PUT/DELETE`), `/api/establishments/reload` e `/api/vet-portal/public/profiles/{id}/service-requests` aceitam anônimos (`BV-AUD-002`, `BV-AUD-004`, `BV-AUD-005`). |
| 2 | **Acesso com token expirado** | Testado (`SessionAuthBearerRevocationAndCorsTest`) | **PASS** | `SessionTokenService` rejeita tokens expirados com `401 Unauthorized`. |
| 3 | **Acesso com token inválido** | Testado (`SessionAuthBearerRevocationAndCorsTest`, `OidcExchangeSecurityTest`) | **PASS** | Assinaturas HMAC inválidas, tokens OIDC forjados, `alg=none` e HS256 são rejeitados com `401`. |
| 4 | **Acesso com sessão revogada** | Testado (`SessionAuthBearerRevocationAndCorsTest`) | **PASS** | Cookie ou Bearer revogado após `/api/auth/logout` retorna `401` (verificado em `revoked_sessions`). |
| 5 | **Alteração de identificador (IDOR)** | Testado (`TutorAndPetsResourceTest`, `ServiceRequestLifecycleResourceTest`, `ChatPrivacyAndNotificationsTest`, `PricingSpecialtiesAndAdjustmentsTest`) + Inspecionado | **PARCIAL — RESSALVA** | Pets, atendimentos, chat, deslocamento, acréscimos e notificações bloqueiam terceiros (`403`/`404`). **Ressalva:** `AvatarMediaResource` mantém acesso do vet à foto de tutor/pet de chamados recusados/expirados (`BV-AUD-015`). |
| 6 | **Tentativa de escalada de privilégios** | Testado (`TutorAndPetsResourceTest`) + Inspecionado | **PARCIAL — RESSALVA** | Login cruzado Tutor↔Vet bloqueado (`403`), ações vet-only/tutor-only bloqueadas (`403`). **Ressalva:** `POST /api/auth/roles` permite auto-promoção irrestrita de Tutor para `VETERINARIAN` sem verificação de CRMV (`BV-AUD-017`). |
| 7 | **Envio de campos não permitidos (Mass Assignment)** | Testado (`PricingSpecialtiesAndAdjustmentsTest`) + Inspecionado | **PASS (fluxo principal)** | DTOs isolados (`record`) impedem sobrescrita de `accountId`, `roles`, `originalPrice`, `finalPrice`. `estimatedValue` enviado pelo cliente no aceite/conclusão é ignorado pelo backend. |
| 8 | **Tentativa de XSS** | Inspecionado (todos os `.js`/`.html` + `EmailTemplateRenderer`) | **PASS (com ressalva CSP/SRI)** | Nenhum sink `innerHTML` recebe entrada externa; DOM usa `textContent` e e-mails usam `escapeHtml()`. Porém faltam CSP (`BV-AUD-009`) e SRI (`BV-AUD-013`), e `localStorage` guarda token (`BV-AUD-008`). |
| 9 | **Tentativa de SQL/JPQL Injection** | Inspecionado (repositórios JPA + `scripts/`) | **PASS** | Todas as consultas JPQL/Panache e SQL Python utilizam bind parameters. |
| 10 | **Requisições excessivas (Rate Limiting)** | Testado (`LoginRateLimitingSecurityTest`) + Inspecionado | **FALHA CONFIRMADA** | Login bloqueia após 5 falhas/IP (`429` + `Retry-After`) e chat limita 25 msg/min. **Falha:** `X-Forwarded-For` forjável burla o rate limit do login (`BV-AUD-006`); `/register`, `/establishments/reload` e `/geocoding/search` não possuem rate limit. |
| 11 | **Manipulação de valores financeiros** | Testado (`PricingSpecialtiesAndAdjustmentsTest`) + Inspecionado | **PARCIAL — BYPASS LEGADO** | Fluxo `/api/service-requests/*` bloqueia conclusão com pendência (`409`), ignora `estimatedValue` do cliente e calcula `finalPrice` imutável. **Falha:** rota legada `PATCH /api/vet-portal/me/service-requests/{id}/status` permite contornar todas essas travas (`BV-AUD-003`). |
| 12 | **Acesso a mensagens de outro atendimento** | Testado (`ChatPrivacyAndNotificationsTest`, `floating-chat-state.test.mjs`) | **PASS** | Terceiros recebem `403`, anônimos `401`, e o frontend isola contas por `accountId` + `sessionEpoch`. |
| 13 | **Acesso antecipado a endereços domiciliares** | Testado (`ServiceRequestLifecycleResourceTest`) | **PASS** | Antes do aceite (`PENDING`), o vet recebe apenas `serviceRegion` com `addressRevealed=false` e coordenadas `null`. |
| 14 | **Acesso após logout** | Testado (`SessionAuthBearerRevocationAndCorsTest`, `floating-chat-state.test.mjs`) | **PASS** | Token revogado no servidor (`401`) e estado visual/chat/notificações limpos no navegador (incluindo `pageshow` bfcache). |
| 15 | **Requisições concorrentes no mesmo atendimento** | Testado (`ServiceRequestLifecycleResourceTest`, `PricingSpecialtiesAndAdjustmentsTest`) | **PASS** | Aceites simultâneos e decisões simultâneas (`approve` vs `reject`) no mesmo acréscimo garantem exatamente 1 sucesso (`200`) e 1 conflito (`409`). |

---

## 3. Separação Explícita de Cobertura

- **Efetivamente testado (dinâmico local):** 47 testes Quarkus/REST Assured originais + 12 novos testes de segurança da Fase 1 (**59/59 PASS**), 7/7 testes Node.js, E2E visual em 5 etapas no Chrome (`localhost:8081`).
- **Apenas inspecionado (estático):** `Dockerfile`, `.github/workflows/ci.yml`, `application.properties`, `pom.xml`, `AvatarMediaResource`, `PhotoUrlValidator`, `SmtpEmailSenderAdapter`, `EmailOutboxWorker`, `scripts/migrate_csv_to_postgres.py`, cabeçalhos HTTP e arquivos HTML/JS.
- **Não foi possível validar neste ambiente:** varredura de banco de CVEs (`Trivy`/`OSV-Scanner`/`OWASP Dependency-Check`), SAST automatizado (`Semgrep`), scan de histórico Git (`Gitleaks`), DAST (`OWASP ZAP`), fluxo OIDC real contra Google/Microsoft em HTTPS, boot de produção no Render com `BUSCAVET_JWT_SECRET` real, cabeçalhos reais do proxy Render e permissões reais do PostgreSQL/Render em produção.

---

## 4. Atualização Pós-Fase 1 (2026-12-28)

Após a remediação de `BV-AUD-001` a `BV-AUD-006` (detalhes em `docs/security/PHASE_1_REMEDIATION_REPORT.md`):

| Verificação Pós-Fase 1 | Comando | Resultado | Cobertura Adicionada |
|---|---|---|---|
| **Suíte Backend Completa** | `.\mvnw.cmd test` | **59 / 59 PASS** (0 falhas, 0 erros) | `SessionTokenServiceSecurityTest` (4), `VeterinarianResourceTest` (+1 segurança + CRUD autenticado), `Phase1SecurityRemediationTest` (7) |
| **Suíte Frontend + Sintaxe** | `node --check VeterinarianApiService.js && node --test src/test/js/*.test.mjs` | **7 / 7 PASS** | Regressão zero no frontend |

### Cenários da Seção 2 reavaliados após a Fase 1
- **#1 (Acesso sem autenticação a endpoint privado):** **PASS (Fase 1)** — `POST/PUT/DELETE /api/veterinarians`, `POST /api/establishments/reload` e `POST /api/vet-portal/public/profiles/{id}/service-requests` agora retornam `401 Unauthorized` para anônimos e `403 Forbidden` para papéis/proprietários não autorizados.
- **#10 (Requisições excessivas / Rate Limiting):** **PARCIAL (melhorado na Fase 1)** — `X-Forwarded-For` forjável não contorna mais o bloqueio `429` no login (`ClientIpResolver`), `InMemoryLoginRateLimiter` possui limite de memória/expiração via Caffeine e criação de chamados possui rate limit por tutor (`429` + `Retry-After`) + proteção contra duplicidade (`409`). Pendente validação atrás do proxy real do Render e expansão para `/register` e `/geocoding/search` na Fase 2.
- **#11 (Manipulação de valores financeiros):** **PASS** — bypass na rota legada `PATCH /api/vet-portal/me/service-requests/{id}/status` eliminado; todas as transições passam exclusivamente por `ServiceRequestLifecycleService`, bloqueando conclusão com acréscimo pendente (`409`), impedindo reabertura de `COMPLETED` (`409`) e preservando `finalPrice` imutável.

---

## 5. Atualização Pós-Fase 2 — `BV-AUD-007`, `BV-AUD-008` e `BV-AUD-009` (2026-12-28)

| Verificação Pós-Fase 2 | Comando | Resultado | Cobertura Adicionada |
|---|---|---|---|
| **Suíte Backend Completa (Clean Build)** | `.\mvnw.cmd clean test` | **63 / 63 PASS** (0 falhas, 0 erros) | `Phase2SecurityRemediationTest` (+4 testes: Open Redirect/magic bytes, strip EXIF JPEG/PNG + CSP sandbox, token omitido no JSON web + `HttpOnly`, cabeçalhos globais + CSP estrita) |
| **Suíte Frontend + Sintaxe** | `node --check theme-init.js main.js && node --test src/test/js/*.test.mjs` | **9 / 9 PASS** (0 falhas) | `security-frontend.test.mjs` (+2 testes: zero gravação/leitura de token em `localStorage`, zero `<script>` inline nas 3 páginas HTML) |

### Cenários da Seção 2 reavaliados após `BV-AUD-007`, `BV-AUD-008` e `BV-AUD-009`
- **#8 (Tentativa de XSS / Defesa em Profundidade no Navegador):** **PASS** — páginas HTML servidas com CSP restritiva sem `unsafe-inline` em `script-src` e sem `unsafe-eval`, scripts inline eliminados (`/js/theme-init.js`), `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy`, `HSTS` em `%prod`, token removido do `localStorage` e omitido do JSON web (cookie `HttpOnly` exclusivo), MapLibre 5.3.0 protegido com SRI `sha384` (`BV-AUD-013`), e avatares servidos com `Content-Security-Policy: default-src 'none'; sandbox` após validação de magic bytes e limpeza de EXIF/metadados.

---

## 6. Atualização Pós-Fase 3 — Itens Médios e Baixos `BV-AUD-010` a `BV-AUD-016` (2026-12-28)

| Verificação Pós-Fase 3 | Comando | Resultado | Cobertura Adicionada |
|---|---|---|---|
| **Build & Suíte Backend Completa** | `.\mvnw.cmd clean verify` | **66 / 66 PASS** (0 falhas, 0 erros) | `Phase3MediumSecurityRemediationTest` (+2: senhas/rate limit `/register`, revogação de avatar pós-recusa + paginação pública), `SmtpEmailSenderAdapterSecurityTest` (+1: `checkserveridentity=true` + hash PII), `OidcExchangeSecurityTest` (+assert de anti-replay `401`) |
| **Suíte Frontend + Supply Chain** | `node --test src/test/js/*.test.mjs` | **10 / 10 PASS** (0 falhas) | Verificação SRI `sha384` + `crossorigin="anonymous"` nas 3 páginas HTML (`BV-AUD-013`) e `Dockerfile` hermético + `HEALTHCHECK` (`BV-AUD-010`) |
| **Auditoria do Artefato de Produção** | Inspeção de `target/quarkus-app/lib` | **PASS** | Zero JARs `h2` empacotados em produção; extensão `smallrye-jwt` removida dos recursos instalados |
