# Plano Priorizado de Correção de Segurança — BuscaVet

> Organizado em **5 fases sequenciais** com base na severidade CVSS 4.0 e risco real antes do lançamento público.

---

## Fase 1 — Emergencial (Bloqueadores de Produção — Críticas e Altas)

| ID | Correção | Arquivos Afetados | Alteração Necessária | Risco de Regressão | Dependências | Testes Necessários | Prioridade | Status |
|---|---|---|---|---|---|---|---|---|
| `BV-AUD-001` | Eliminar fallback do segredo HMAC em produção | `application.properties`, `SessionTokenService.java` | Remover valor default da propriedade base; manter default apenas em `%dev`/`%test`; validar no startup que em `prod` o segredo tem ≥ 32 bytes e não é placeholder. | Baixo (exige `BUSCAVET_JWT_SECRET` configurado no Render) | Variável `BUSCAVET_JWT_SECRET` no Render | Teste unitário de fail-fast no construtor de `SessionTokenService` | **P0** | **CORRIGIDA, MAS NÃO VALIDADA EM PRODUÇÃO** |
| `BV-AUD-002` | Proteger ou desativar escrita em `/api/veterinarians` | `VetResource.java`, `VetService.java`, `Vet.java`, `VetJpaEntity.java`, `VetMapper.java`, `VeterinarianApiService.js` | Exigir autenticação `VETERINARIAN` + validação de proprietário (`owner_account_id`) em `POST`, `PUT` e `DELETE`, mantendo `GET` público. | Médio (`VeterinarianResourceTest.java` atualizado + migration SQL `phase1-security-hardening-migration.sql`) | Aplicar coluna `vets.owner_account_id` no PostgreSQL | Testes de `401`/`403` anônimo, tutor e terceiros + integridade preservada | **P0** | **CORRIGIDA E VALIDADA** |
| `BV-AUD-003` | Fechar bypass na rota legada `PATCH /api/vet-portal/me/service-requests/{id}/status` | `VetAccountResource.java`, `VetAccountManagementService.java` | Remover escrita direta de status e delegar estritamente para `ServiceRequestLifecycleService`. | Baixo (frontend já usa `/api/service-requests/{id}/*`) | Nenhuma | Teste tentando burlar bloqueio de acréscimo pendente, pular estados ou reabrir `COMPLETED` | **P0** | **CORRIGIDA E VALIDADA** |
| `BV-AUD-004` | Bloquear criação anônima em `POST /api/vet-portal/public/profiles/{id}/service-requests` | `VetAccountResource.java`, `VetAccountManagementService.java`, `ServiceRequestLifecycleService.java` | Exigir autenticação `TUTOR`, delegar para `ServiceRequestLifecycleService.createRequest`, adicionar rate limit por tutor (`429`) e proteção contra duplicidade (`409`). | Baixo (Área do Tutor já envia sessão autenticada) | Nenhuma | Testes `401` anônimo, `403` vet-only, `201` tutor, `409` duplicidade, `429` burst | **P0** | **CORRIGIDA E VALIDADA** |
| `BV-AUD-005` | Proteger `POST /api/establishments/reload` | `VeterinaryEstablishmentResource.java`, `application.properties` | Desabilitar por padrão (`buscavet.admin.reload-enabled=false`), exigir `X-Admin-Token` dedicado (tempo constante), cooldown (60s), bloqueio de concorrência (`409`) e auditoria em log. | Muito baixo | `BUSCAVET_ADMIN_RELOAD_ENABLED` + `BUSCAVET_ADMIN_RELOAD_TOKEN` apenas quando necessário | Testes `401`/`403` para público/tutor/vet + stub para concorrência (`409`) e cooldown (`429`) | **P0** | **CORRIGIDA E VALIDADA** |
| `BV-AUD-006` | Corrigir origem IP no Rate Limiter e limitar memória | `ClientIpResolver.java`, `AuthResource.java`, `InMemoryLoginRateLimiter.java`, `application.properties` | Ler peer TCP real, validar proxies confiáveis (`trusted-proxies`), caminhar `X-Forwarded-For` da direita para a esquerda e limitar buckets via Caffeine (`maximumSize` + `expireAfterAccess`). | Baixo | Validar CIDR do proxy Render em homologação; Redis para multi-instância | Testes unitários de `ClientIpResolver`, anti-bypass REST (`429`) e teto de memória/expiração | **P1** | **CORRIGIDA, MAS NÃO VALIDADA EM PRODUÇÃO** |
| `BV-AUD-007` | Eliminar Open Redirect e validar binário/EXIF de fotos | `PhotoUrlValidator.java`, `AvatarMediaResource.java` | Allowlist estrita de hosts OIDC (Google/Microsoft), rejeição de URLs externas arbitrárias, bloqueio de redirect não confiável, validação de *magic bytes* PNG/JPEG/WebP, re-encoding/remoção de EXIF/tEXt/XMP e CSP `sandbox`. | Baixo (fotos OIDC existentes preservadas via allowlist) | Nenhuma | Testes de rejeição de URL externa, payload falso PNG/MIME mismatch e remoção de EXIF/tEXt | **P1** | **CORRIGIDA E VALIDADA** |
| `BV-AUD-008` | Remover token do `localStorage` e do corpo JSON web | `AuthResource.java`, `main.js`, `application.properties` | Removido `localStorage.setItem/getItem(TOKEN_KEY)` em `main.js` (com limpeza defensiva de legado), adicionado `X-BuscaVet-Client: web` e omissão do `token` no JSON + `Cache-Control: no-store` para clientes browser (sessão exclusiva por cookie `HttpOnly`). | Baixo (clientes Bearer/API sem header web permanecem compatíveis) | Nenhuma | Testes backend (token `null` no JSON + cookie `HttpOnly`) e Node.js (zero escrita/leitura em `localStorage`) | **P1** | **CORRIGIDA E VALIDADA** |

---

## Fase 2 — Segurança Estrutural (Autenticação, Autorização, APIs e Banco)

| ID | Correção | Arquivos Afetados | Alteração Necessária | Risco de Regressão | Dependências | Testes Necessários | Prioridade |
|---|---|---|---|---|---|---|---|
| `BV-AUD-011` | Endurecer política de senhas e proteção contra enumeração | `AuthService.java`, `AuthResource.java`, `index.html`, locales `i18n` | Mínimo elevado para 10 caracteres + letra/número + blocklist de senhas fracas + rate limit em `/register` (10 req/15min por IP). | Baixo | Atualização de mensagens i18n (concluída) | Testes de senhas fracas (`400`) e burst `/register` (`429`) | **P1** *(MITIGADA — verificação de e-mail pendente)* |
| `BV-AUD-012` | Anti-replay e obrigatoriedade de `state`/`nonce` em `/oidc/exchange` | `JwksOidcIdTokenVerifier.java`, `OidcExchangeSecurityTest.java` | Cache anti-replay Caffeine por `provider + jti/SHA-256` bloqueando reuso de ID Tokens OIDC. | Baixo | Nenhuma | Teste de replay de ID Token retornando `401` | **P2** *(CORRIGIDA E VALIDADA)* |
| `BV-AUD-014` | Desabilitar Swagger UI em prod e migrar para Flyway + FKs | `application.properties` | `quarkus.swagger-ui.always-include=false` em raiz/`%prod` (habilitado apenas em `%dev`). Migração Flyway + FKs permanece pendente de validação em homologação PostgreSQL. | Baixo (Swagger) / Médio (Flyway) | Homologação PostgreSQL para Flyway | Build Quarkus limpo sem avisos | **P2** *(MITIGADA)* |
| `BV-AUD-017` | Validação de CRMV e verificação profissional em `/api/auth/roles` | `AuthService.java`, `VetProfileEntity.java` | Validar formato oficial do CRMV e adicionar flag `verified` (`false` por padrão) visível na UI até validação documental. | Baixo | Definição de regra de negócio | Testes unitários de formato CRMV e flag `verified` | **P2** |
| `BV-AUD-018` | Rate limit em atualização de localização/ETA | `ServiceTravelService.java` | Limitar frequência de `PATCH /travel/location` e `PATCH /travel/eta` por atendimento (ex.: máx. 1 req / 3s). | Muito baixo | Nenhuma | Teste de rajada em `/travel/location` | **P2** |

---

## Fase 3 — Privacidade e Conformidade LGPD

| ID | Correção | Arquivos Afetados | Alteração Necessária | Risco de Regressão | Dependências | Testes Necessários | Prioridade |
|---|---|---|---|---|---|---|---|
| `BV-AUD-015` | Restringir acesso a avatares privados e paginar perfis públicos | `AvatarMediaResource.java`, `VetAccountResource.java` | Revogado acesso de vet a avatares privados de tutor/pet em chamados `REJECTED`/`EXPIRED`/`CANCELLED` pré-aceite; paginação (`offset`/`limit` máx. 100, padrão 50) em `GET /api/vet-portal/public/profiles`. | Baixo | Nenhuma | Testes de `403` pós-recusa e limite de paginação | **P2** *(CORRIGIDA E VALIDADA)* |
| `BV-AUD-016` | Mascarar PII nos logs de e-mail e endurecer TLS SMTP | `SmtpEmailSenderAdapter.java`, `EmailOutboxWorker.java` | Substituído e-mail em claro por hash SHA-256 truncado / `outboxId` nos logs e ativado `mail.smtp.ssl.checkserveridentity=true`. | Muito baixo | Nenhuma | `SmtpEmailSenderAdapterSecurityTest` | **P2** *(CORRIGIDA E VALIDADA)* |
| `BV-AUD-018` | Fluxo de exclusão/anonimização de conta e retenção | `AuthResource.java`, `AuthService.java`, job de limpeza | Implementar `DELETE /api/auth/me` (revoga sessões, anonimiza PII preservando integridade fiscal/clínica conforme política jurídica) e expurgo programado de `email_outbox` antigos (`SENT`/`FAILED` > 90 dias). | Médio | Definição jurídica de prazo de guarda | Testes de anonimização e invalidação pós-exclusão | **P3** |

---

## Fase 4 — Infraestrutura, Cabeçalhos HTTP, CI/CD e Dependências

| ID | Correção | Arquivos Afetados | Alteração Necessária | Risco de Regressão | Dependências | Testes Necessários | Prioridade |
|---|---|---|---|---|---|---|---|
| `BV-AUD-009` | Cabeçalhos HTTP de segurança + CSP sem `unsafe-inline` | `SecurityHeadersFilter.java`, `index.html`, `user-home.html`, `vet-home.html`, `js/theme-init.js`, `application.properties` | Script inline extraído para `/js/theme-init.js` nas 3 páginas HTML e cabeçalhos globais via `Filters` do Quarkus HTTP (`CSP` sem `unsafe-inline` em `script-src`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy` e `HSTS` em `%prod`). | Baixo (origens MapLibre/OpenFreeMap/OSRM/Google Fonts/avatares OIDC liberadas na CSP) | Nenhuma | Testes REST Assured nas 3 páginas HTML + `/api/*` e teste Node.js garantindo zero scripts inline | **P1** *(CORRIGIDA E VALIDADA)* |
| `BV-AUD-013` | Subresource Integrity (SRI) ou self-hosting do MapLibre | `index.html`, `user-home.html`, `vet-home.html` | Adicionados hashes reais `integrity="sha384-..."` + `crossorigin="anonymous"` nas 3 páginas HTML. | Muito baixo | Nenhuma | Verificação automatizada em `security-frontend.test.mjs` | **P2** *(CORRIGIDA E VALIDADA)* |
| `BV-AUD-010` | Corrigir `Dockerfile`, limpar `pom.xml` e endurecer CI | `Dockerfile`, `.dockerignore`, `pom.xml`, `.github/workflows/ci.yml` | Removido `git clone` do Dockerfile (build hermético com `COPY` + `HEALTHCHECK`), `quarkus-jdbc-h2` movido para `<scope>test</scope>`, `quarkus-smallrye-jwt*` removido do `pom.xml`, CI atualizado com `permissions: contents: read`, Node tests, Gitleaks e Trivy. | Baixo | Testar `docker build` no Render | `mvnw clean verify` + ausência de `h2` em `target/quarkus-app/lib` + `security-frontend.test.mjs` | **P2** *(CORRIGIDA E VALIDADA)* |

---

## Fase 5 — Prevenção Contínua

1. **Suite de regressão AppSec no CI:** incluir testes automatizados obrigatórios para todos os achados `BV-AUD-001` a `BV-AUD-017` em cada Pull Request.
2. **Automação SCA/SAST/DAST:** executar **Trivy** (filesystem + Docker image), **Semgrep** (regras Java/JS OWASP), **Gitleaks** e **OWASP ZAP Baseline** contra ambiente de homologação HTTPS antes de cada release.
3. **Privilégio mínimo no PostgreSQL (Render):** criar usuário de banco de runtime com permissões apenas de DML (`SELECT`, `INSERT`, `UPDATE`, `DELETE`) e usuário separado exclusivo para execução de migrations DDL.
4. **Rotação de segredos e monitoramento:** política periódica de rotação de `BUSCAVET_JWT_SECRET`, credenciais SMTP e secrets OIDC, com alertas em picos de `401`, `403`, `429` e falhas `EmailOutbox`.
