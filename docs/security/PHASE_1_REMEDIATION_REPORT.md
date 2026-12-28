# Relatório Técnico — Fase 1: Correção Emergencial de Segurança (BuscaVet)

- **Data:** 2026-12-28
- **Branch:** `feat/vet-specialties-pricing-adjustments` (base: `29d72a1`)
- **Referência:** `docs/security/SECURITY_AUDIT_REPORT.md` (achados `BV-AUD-001` a `BV-AUD-006`)
- **Escopo:** Remediação emergencial dos 6 bloqueadores críticos e altos definidos na Fase 1, sem alterações visuais, sem modificação da base nacional CSV e sem deploy/push/merge.

---

## 1. Resumo Executivo por Vulnerabilidade

| ID | Severidade | Vulnerabilidade | Status Final | Validação Executada |
|---|---|---|---|---|
| `BV-AUD-001` | **CRÍTICA** | Segredo HMAC-SHA256 com fallback hardcoded | **CORRIGIDA, MAS NÃO VALIDADA EM PRODUÇÃO** | Testes unitários de fail-fast (`SessionTokenServiceSecurityTest`: 4/4 PASS). Requer configuração/rotação coordenada de `BUSCAVET_JWT_SECRET` no Render. |
| `BV-AUD-002` | **CRÍTICA** | CRUD legado `/api/veterinarians` sem autenticação/autorização | **CORRIGIDA E VALIDADA** | Testes REST Assured (`VeterinarianResourceTest`: 9/9 PASS — `401` anônimo, `403` tutor/terceiros/spoofing, `201/200/204` proprietário). Requer aplicar `phase1-security-hardening-migration.sql` (ou `schema-management=update`) no PostgreSQL. |
| `BV-AUD-003` | **ALTA** | Bypass da máquina de estados e fechamento financeiro em `PATCH /api/vet-portal/me/service-requests/{id}/status` | **CORRIGIDA E VALIDADA** | Testes REST Assured (`Phase1SecurityRemediationTest` — bloqueio de salto de estado `409`, trava de acréscimo pendente `409`, cálculo de `finalPrice`, bloqueio de reabertura `409`, `400` para status vazio/nulo, `403` terceiros). |
| `BV-AUD-004` | **ALTA** | Criação pública sem autenticação em `POST /api/vet-portal/public/profiles/{id}/service-requests` | **CORRIGIDA E VALIDADA** | Testes REST Assured (`Phase1SecurityRemediationTest` — `401` anônimo, `403` vet-only, `201` tutor autenticado via `ServiceRequestLifecycleService`, `409` duplicidade, `429` + `Retry-After` rate limit por tutor, `403` pet de terceiro). |
| `BV-AUD-005` | **ALTA** | Endpoint administrativo `POST /api/establishments/reload` público | **CORRIGIDA E VALIDADA** | Testes REST Assured + teste unitário com stub (`Phase1SecurityRemediationTest` — `401` anônimo, `403` tutor/vet/desabilitado/token inválido, `409` concorrência, `429` cooldown, `200` em `GET /status` e `GET /nearby`, sem recarga real do CSV). |
| `BV-AUD-006` | **ALTA** | Bypass do rate limiting via `X-Forwarded-For` forjável e risco de OOM | **CORRIGIDA, MAS NÃO VALIDADA EM PRODUÇÃO** | Testes unitários + REST Assured (`ClientIpResolver`, `Phase1SecurityRemediationTest`, `LoginRateLimitingSecurityTest` — `X-Forwarded-For` ignorado fora de proxies confiáveis, leitura direita-para-esquerda sob proxy confiável, limite de memória Caffeine e expiração validados). Requer validação do encadeamento real de headers atrás do proxy Render. |

---

## 2. Detalhamento Técnico das Correções

### 2.1 `BV-AUD-001` — Segredo HMAC-SHA256 sem fallback hardcoded

- **Evidência original:** `application.properties:56` definia `buscavet.auth.jwt-secret=${BUSCAVET_JWT_SECRET:dev-only-change-in-production-min-32-chars-secret-key}` e `SessionTokenService` aceitava qualquer string sem validação de tamanho, entropia ou placeholder.
- **Correção implementada:**
  - Removido o fallback da propriedade raiz em `src/main/resources/application.properties` (`buscavet.auth.jwt-secret=${BUSCAVET_JWT_SECRET}`).
  - Chaves de desenvolvimento e teste isoladas exclusivamente em `%dev` e `%test`.
  - Adicionado `SessionTokenService.validateSecret(secret, productionMode)` exigindo:
    - Segredo não nulo/vazio;
    - Mínimo de **32 bytes UTF-8** (256 bits);
    - Mínimo de **8 caracteres distintos** (barreira contra chaves triviais/baixa entropia);
    - Em modo produção (`prod` ou perfil sem `dev`/`test`), rejeição explícita de substrings conhecidas de placeholder/dev/test (`dev-only`, `local-dev`, `test-only`, `change-in-production`, `changeme`, `placeholder`, `default-secret`, `secret-key`, `buscavet-dev`, `example`).
  - Nenhuma mensagem de exceção ou log imprime o valor do segredo.
  - Nenhum segredo é gerado aleatoriamente no boot, preservando sessões válidas entre reinicializações com a mesma chave externa.
- **Arquivos modificados/criados:**
  - `src/main/resources/application.properties`
  - `src/main/java/br/com/buscavet/application/service/SessionTokenService.java`
  - `src/test/java/br/com/buscavet/application/service/SessionTokenServiceSecurityTest.java`
- **Procedimento operacional no Render e rotação coordenada:**
  1. Gerar uma chave criptográfica aleatória de 48+ bytes (ex.: `openssl rand -base64 48` ou gerador seguro equivalente — nunca usar strings previsíveis).
  2. Configurar a variável de ambiente `BUSCAVET_JWT_SECRET` no painel do serviço no Render (Environment → Secret/Env Var) **antes** do próximo deploy.
  3. **Atenção à rotação:** se o ambiente anterior operou com o fallback padrão antigo, agendar uma janela de manutenção para rotacionar `BUSCAVET_JWT_SECRET`. A troca da chave invalidará automaticamente todas as sessões assinadas pela chave antiga, exigindo novo login dos usuários (comportamento esperado e seguro). Não executar rotação sem aprovação operacional.
  4. Em ambiente local (`%dev`), pode-se opcionalmente definir `BUSCAVET_JWT_SECRET` no shell ou usar a chave exclusiva de `%dev` (bloqueada em produção).

---

### 2.2 `BV-AUD-002` — Proteção do CRUD legado `/api/veterinarians`

- **Mapeamento de consumidores:**
  - `GET /api/veterinarians` e `GET /api/veterinarians/{id}`: consumidos por `VeterinarianApiService.js` (e `user-home.js` via `fetchVeterinariansMerged`) para leitura pública no mapa.
  - `POST /api/veterinarians`: referenciado em `VeterinarianApiService.createVeterinarian` (atualizado com `credentials: "include"`).
  - `PUT /api/veterinarians/{id}` e `DELETE /api/veterinarians/{id}`: usados apenas por testes/integrações legadas.
- **Correção implementada:**
  - `GET /api/veterinarians` e `GET /api/veterinarians/{id}` mantidos públicos sem alteração do contrato de leitura.
  - `POST`, `PUT /{id}` e `DELETE /{id}` em `VetResource` agora exigem autenticação válida com papel `AccountRole.VETERINARIAN` via `SessionAuthenticationService` (`401` anônimo, `403` para `TUTOR`).
  - Adicionado campo `ownerAccountId` (`owner_account_id BIGINT`) em `Vet`, `VetJpaEntity` e `VetMapper` (com script SQL idempotente em `src/main/resources/db/phase1-security-hardening-migration.sql`).
  - Em `VetService.create`, o `ownerAccountId` é sempre derivado exclusivamente da sessão autenticada (ignorando quaisquer campos extras no JSON).
  - Em `VetService.update` e `VetService.delete`, verifica-se existência (`404`) e propriedade estrita (`existing.ownerAccountId() != null && existing.ownerAccountId().equals(requesterAccountId)` → caso contrário `403 Forbidden`, protegendo inclusive registros legados sem proprietário contra alteração/exclusão por terceiros).
- **Arquivos modificados/criados:**
  - `src/main/java/br/com/buscavet/domain/model/templates/Vet.java`
  - `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/entities/VetJpaEntity.java`
  - `src/main/java/br/com/buscavet/infrastructure/persistence/jpa/mappers/VetMapper.java`
  - `src/main/java/br/com/buscavet/application/service/VetService.java`
  - `src/main/java/br/com/buscavet/interfaces/rest/VetResource.java`
  - `src/main/resources/META-INF/resources/js/services/VeterinarianApiService.js`
  - `src/main/resources/db/phase1-security-hardening-migration.sql`
  - `src/test/java/br/com/buscavet/interfaces/rest/VeterinarianResourceTest.java`

---

### 2.3 `BV-AUD-003` — Eliminação do bypass de máquina de estados e fechamento financeiro

- **Evidência original:** `PATCH /api/vet-portal/me/service-requests/{requestId}/status` chamava `VetAccountManagementService.updateServiceRequestStatus(...)`, sobrescrevendo `status` diretamente em `vet_service_requests` sem `canTransitionTo(...)`, sem checagem de acréscimos pendentes, sem cálculo de `finalPrice`, sem eventos e sem notificações; status `null`/vazio era convertido em `PENDING`.
- **Correção implementada:**
  - **Removido** o método `VetAccountManagementService.updateServiceRequestStatus` (garantindo que nenhum ponto do código consiga alterar status fora do `ServiceRequestLifecycleService`).
  - `VetAccountResource.updateStatus` passou a validar presença obrigatória de `status` não vazio (`400 Bad Request`), rejeitar transições diretas para `PENDING` ou `EXPIRED` (`409 Conflict`) e delegar estritamente cada transição para o método correspondente de `ServiceRequestLifecycleService`:
    - `ACCEPTED` / `SCHEDULED` → `acceptRequest(...)`
    - `REJECTED` → `rejectRequest(...)`
    - `IN_PROGRESS` → `startCare(...)`
    - `COMPLETED` → `completeCare(...)` (aplica bloqueio de acréscimos pendentes, calcula/congela `finalPrice`, encerra deslocamento, grava evento e notifica)
    - `CANCELLED` → `cancelRequest(...)`
    - `NO_SHOW` → `markNoShow(...)`
- **Arquivos modificados:**
  - `src/main/java/br/com/buscavet/interfaces/rest/VetAccountResource.java`
  - `src/main/java/br/com/buscavet/application/service/VetAccountManagementService.java`
  - `src/test/java/br/com/buscavet/interfaces/rest/Phase1SecurityRemediationTest.java`

---

### 2.4 `BV-AUD-004` — Proteção de `POST /api/vet-portal/public/profiles/{id}/service-requests` e controles anti-abuso

- **Evidência original:** Endpoint público sem autenticação, sem validação de preço/modalidade/especialidade, sem rate limiting e sem detecção de duplicidade, gravando direto em `vet_service_requests`.
- **Correção implementada:**
  - **Removido** o método legado sem autenticação `VetAccountManagementService.createServiceRequest`.
  - `VetAccountResource.requestService` agora exige sessão autenticada com papel `AccountRole.TUTOR` (`401` anônimo, `403` para contas sem papel `TUTOR`), ignora `tutorName` enviado pelo cliente (derivando identidade exclusivamente da sessão autenticada) e delega integralmente para `ServiceRequestLifecycleService.createRequest(...)`.
  - Em `ServiceRequestLifecycleService.createRequest(...)` foram adicionados controles defensivos válidos para **ambas** as rotas de criação (`/api/service-requests` e rota legada compatível):
    - **Rate limiting por tutor** com cache Caffeine limitado (`buscavet.requests.rate-limit.max-per-window=15`, `window-seconds=600`, `max-buckets=10000`), retornando `429 Too Many Requests` com header `Retry-After`.
    - **Detecção de duplicidade recente** (`buscavet.requests.duplicate-window-seconds=60`): bloqueia com `409 Conflict` reenvio idêntico enquanto já existir solicitação `PENDING` recente para o mesmo veterinário, pet, especialidade, modalidade, urgência, horário e motivo.
- **Arquivos modificados:**
  - `src/main/java/br/com/buscavet/interfaces/rest/VetAccountResource.java`
  - `src/main/java/br/com/buscavet/application/service/VetAccountManagementService.java`
  - `src/main/java/br/com/buscavet/application/service/ServiceRequestLifecycleService.java`
  - `src/test/java/br/com/buscavet/interfaces/rest/Phase1SecurityRemediationTest.java`

---

### 2.5 `BV-AUD-005` — Proteção administrativa de `POST /api/establishments/reload`

- **Evidência original:** Endpoint público sem autenticação, autorização, cooldown ou bloqueio de concorrência.
- **Correção implementada:**
  - Desabilitado por padrão via `buscavet.admin.reload-enabled=${BUSCAVET_ADMIN_RELOAD_ENABLED:false}`.
  - Nenhuma conta `TUTOR` ou `VETERINARIAN` possui privilégio administrativo implícito: chamadas anônimas retornam `401 Unauthorized`; contas de usuário comum sem token administrativo retornam `403 Forbidden`.
  - Quando habilitado explicitamente em ambiente autorizado, exige header `X-Admin-Token` validado em tempo constante (`MessageDigest.isEqual`) contra `BUSCAVET_ADMIN_RELOAD_TOKEN` (mínimo 32 bytes UTF-8).
  - Proteção contra execuções simultâneas via `AtomicBoolean` (`409 Conflict`) e cooldown configurável (`buscavet.admin.reload-cooldown-seconds=60` → `429 Too Many Requests` + `Retry-After`).
  - Logs estruturados de auditoria (`ADMIN_RELOAD_DENIED`, `ADMIN_RELOAD_THROTTLED`, `ADMIN_RELOAD_CONFLICT`, `ADMIN_ESTABLISHMENTS_RELOAD_STARTED`, `ADMIN_ESTABLISHMENTS_RELOAD_COMPLETED`) sem expor credenciais.
  - Endpoints públicos de consulta (`/api/establishments/nearby`, `/bounds`, `/status`, `/{id}`) preservados integralmente.
- **Arquivos modificados:**
  - `src/main/java/br/com/buscavet/interfaces/rest/VeterinaryEstablishmentResource.java`
  - `src/main/resources/application.properties`
  - `src/test/java/br/com/buscavet/interfaces/rest/Phase1SecurityRemediationTest.java`

---

### 2.6 `BV-AUD-006` — Resistência a spoofing de `X-Forwarded-For` e controle de memória no Rate Limiter

- **Evidência original:** `AuthResource.resolveClientOrigin` usava `forwardedFor.split(",")[0]` (controlável pelo atacante) e `InMemoryLoginRateLimiter` usava dois `ConcurrentHashMap` sem limite de tamanho ou limpeza periódica.
- **Correção implementada:**
  - Criado `ClientIpResolver`:
    - Lê o IP real do peer TCP subjacente via `routingContext.request().connection().remoteAddress().host()` (antes da reescrita de proxy do Vert.x).
    - Valida se o peer pertence à lista configurável de proxies confiáveis `buscavet.auth.trusted-proxies` (`127.0.0.1,::1,10.0.0.0/8,172.16.0.0/12,192.168.0.0/16`, com suporte a IPv4/IPv6 e CIDR, sem jamais acionar resolução DNS).
    - Se o peer **não** for proxy confiável, ignora completamente `X-Forwarded-For`.
    - Se o peer **for** proxy confiável, percorre `X-Forwarded-For` **da direita para a esquerda**, ignorando saltos de proxies confiáveis e retornando o **primeiro IP não confiável à direita** — anulando tentativas de bypass por prefixação de IPs falsos à esquerda. Entradas malformadas falham de modo seguro para o IP do peer.
  - `AuthResource.login` atualizado para usar `clientIpResolver.resolve(routingContext, forwardedFor)`.
  - `InMemoryLoginRateLimiter` migrado de `ConcurrentHashMap` ilimitado para `com.github.benmanes.caffeine.cache.Cache` (já presente no runtime do Quarkus, zero novas dependências no `pom.xml`), com:
    - Limite máximo configurável (`buscavet.auth.rate-limit.max-buckets=10000`);
    - Expiração automática após inatividade (`expireAfterAccess(windowSeconds + lockoutSeconds)`) integrada ao `Clock` configurável;
    - Comportamento *fail-closed* em caso de erro inesperado no verificador.
- **Arquivos criados/modificados:**
  - `src/main/java/br/com/buscavet/infrastructure/security/ClientIpResolver.java`
  - `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java`
  - `src/main/java/br/com/buscavet/infrastructure/security/InMemoryLoginRateLimiter.java`
  - `src/main/resources/application.properties`
  - `src/test/java/br/com/buscavet/interfaces/rest/Phase1SecurityRemediationTest.java`

---

## 3. Resultados de Testes (Antes vs. Depois)

| Suíte / Comando | Antes da Fase 1 | Depois da Fase 1 | Falhas / Erros |
|---|---:|---:|---:|
| `.\mvnw.cmd test` (Quarkus + JUnit 5 + REST Assured) | 47 testes | **59 testes** (+12 novos testes de segurança) | **0 falhas, 0 erros** |
| `node --check` + `node --test` (Frontend JS) | 7 testes | **7 testes** | **0 falhas, 0 erros** |

### Novas verificações incluídas (todas passando)
- `SessionTokenServiceSecurityTest` (4 testes): segredo nulo/vazio, curto/baixa entropia sem vazamento em erro, placeholders proibidos em produção e continuidade de tokens entre reinicializações.
- `VeterinarianResourceTest.blocksAnonymousTutorAndThirdPartyMutationsOnLegacyCrud` (1 teste abrangente + 8 existentes adaptados com sessão de veterinário): `401` anônimo, `403` tutor, `403` terceiro com campos forjados, `403` em registro legado sem proprietário e verificação de integridade inalterada no banco.
- `Phase1SecurityRemediationTest` (7 testes):
  1. `legacyStatusEndpointEnforcesStateMachineFinancialClosingAndOwnership` (`BV-AUD-003`)
  2. `legacyPublicServiceRequestRouteRequiresTutorAndEnforcesValidationDuplicateAndRateLimit` (`BV-AUD-004`)
  3. `reloadEndpointBlocksPublicTutorVetAndInvalidAdminTokenWhileKeepingPublicGetWorking` (`BV-AUD-005`)
  4. `reloadEndpointEnforcesEnableFlagAdminTokenCooldownAndConcurrencyWithoutLoadingRealCsv` (`BV-AUD-005`)
  5. `clientIpResolverIgnoresUntrustedHeadersAndExtractsRightmostUntrustedHop` (`BV-AUD-006`)
  6. `attackerCannotBypassLoginRateLimitByPrependingFakeXForwardedForIps` (`BV-AUD-006`)
  7. `loginRateLimiterBoundsMemoryAndEvictsExpiredBuckets` (`BV-AUD-006`)

---

## 4. Riscos de Regressão e Limitações Conhecidas

1. **Ambiente de teste H2 vs. PostgreSQL de produção:** Todos os testes de integração foram executados em H2 em memória (`%test`). Antes do deploy em produção, confirmar que a coluna `vets.owner_account_id` foi criada no PostgreSQL (via `src/main/resources/db/phase1-security-hardening-migration.sql` ou `schema-management.strategy=update`).
2. **Variável obrigatória `BUSCAVET_JWT_SECRET` no Render (`BV-AUD-001`):** A aplicação agora recusa iniciar em produção sem `BUSCAVET_JWT_SECRET` válida (≥ 32 bytes, alta entropia, sem placeholders). Validar a existência dessa variável no Render antes de promover a branch.
3. **Topologia real de proxy do Render (`BV-AUD-006`):** `buscavet.auth.trusted-proxies` inclui por padrão faixas privadas RFC 1918 (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`) e loopback (`127.0.0.1`, `::1`). Caso o proxy de borda do Render encaminhe conexões de outro CIDR, ajustar `BUSCAVET_TRUSTED_PROXIES` conforme o IP do peer observado em homologação. Em cenários multi-instância horizontais, substituir `InMemoryLoginRateLimiter` por adaptador Redis atrás da porta `LoginRateLimiter`.
4. **Achados das Fases 2–4 permanecem abertos:** `BV-AUD-007` (Open Redirect / magic bytes / EXIF), `BV-AUD-008` (token em `localStorage`), `BV-AUD-009` (CSP/headers HTTP) e demais itens médios/baixos seguem planejados para as próximas fases conforme `docs/security/REMEDIATION_PLAN.md`.
