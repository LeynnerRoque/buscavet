# Relatório Técnico de Auditoria Completa de Segurança — BuscaVet

- **Data da auditoria:** 2026-12-28
- **Escopo analisado:** Branch `feat/vet-specialties-pricing-adjustments` (commit `29d72a1`, derivado de `main` @ `6a3e5a7`)
- **Metodologia:** OWASP ASVS 4.0, OWASP Top 10:2021, OWASP API Security Top 10:2023 e diretrizes técnicas de privacidade (LGPD)
- **Documentos complementares:**
  - `docs/security/ENDPOINT_SECURITY_MATRIX.md` (matriz completa dos 49 endpoints REST)
  - `docs/security/REMEDIATION_PLAN.md` (plano de correção em 5 fases)
  - `docs/security/SECURITY_TEST_RESULTS.md` (evidências de testes práticos, estáticos e limitações)
  - `docs/security/PHASE_1_REMEDIATION_REPORT.md` (relatório da Fase 1 — remediação de `BV-AUD-001` a `BV-AUD-006`, concluída em 2026-12-28)

---

## 1. Resumo Executivo

A auditoria aprofundada de código-fonte, configurações, arquitetura, frontend, banco de dados, infraestrutura e testes do **BuscaVet** revelou uma base com controles modernos relevantes em áreas críticas — como **isolamento de participantes no chat/atendimentos**, **validação criptográfica JWKS no OIDC**, **revogação persistida de sessões no logout**, **proteção contra XSS no DOM**, **ocultação pré-aceite do endereço domiciliar** e **fechamento financeiro imutável de acréscimos**.

Contudo, **o sistema NÃO está pronto para disponibilização pública sem remediação prévia** devido a **18 achados técnicos documentados** (2 Críticos, 6 Altos, 7 Médios, 2 Baixos e 1 Informativo), com destaque para:

| Severidade | Confirmadas | Potenciais / Melhorias | Total |
|---|---:|---:|---:|
| **CRÍTICA** | 2 | 0 | **2** |
| **ALTA** | 6 | 0 | **6** |
| **MÉDIA** | 6 | 1 | **7** |
| **BAIXA** | 2 | 0 | **2** |
| **INFORMATIVA** | 0 | 1 | **1** |
| **Total** | **16** | **2** | **18** |

### Achados prioritários (Bloqueadores de Produção — Fase 1)
1. **`BV-AUD-001` (CRÍTICA):** Fallback hardcoded do segredo HMAC-SHA256 de sessão (`buscavet.auth.jwt-secret`) sem falha obrigatória no boot de produção — permite forjar sessões de qualquer `accountId` caso a variável de ambiente não esteja definida.
2. **`BV-AUD-002` (CRÍTICA):** CRUD legado `/api/veterinarians` (`POST`, `PUT`, `DELETE`) totalmente sem autenticação ou autorização.
3. **`BV-AUD-003` (ALTA):** Rota legada `PATCH /api/vet-portal/me/service-requests/{requestId}/status` contorna integralmente a máquina de estados, o bloqueio de acréscimos pendentes e a imutabilidade do `finalPrice`.
4. **`BV-AUD-004` (ALTA):** Rota legada `POST /api/vet-portal/public/profiles/{id}/service-requests` totalmente sem autenticação ou rate limit, permitindo injeção massiva de chamados falsos em qualquer perfil veterinário.
5. **`BV-AUD-005` (ALTA):** `POST /api/establishments/reload` público sem autenticação ou rate limit, permitindo indisponibilidade por recargas sucessivas de 48.276 registros em memória.
6. **`BV-AUD-006` (ALTA):** Bypass do rate limiting de login via cabeçalho `X-Forwarded-For` forjável e crescimento ilimitado de memória (OOM DoS) no `InMemoryLoginRateLimiter`.
7. **`BV-AUD-007` (ALTA):** Open Redirect em domínio confiável e ausência de validação de *magic bytes* / remoção de EXIF em uploads de imagem (`PhotoUrlValidator` + `AvatarMediaResource`).
8. **`BV-AUD-008` (ALTA):** Token de sessão exposto no corpo JSON das respostas de autenticação e persistido em `window.localStorage` (`main.js`), anulando o isolamento `HttpOnly`.

---

## 2. Escopo da Auditoria

- **Backend Java 21 / Quarkus 4.0.1:** 11 recursos REST (`interfaces/rest/`), 17 serviços de aplicação (`application/service/`), adaptadores de segurança/OIDC/e-mail/geocodificação (`infrastructure/`), entidades JPA e repositórios (`infrastructure/persistence/`), `application.properties` e `pom.xml`.
- **Frontend:** `index.html`, `user-home.html`, `vet-home.html`, `css/styles.css`, todos os módulos JavaScript ES Modules em `src/main/resources/META-INF/resources/js/`.
- **Infraestrutura e Pipeline:** `Dockerfile`, `.github/workflows/ci.yml`, migrations SQL em `src/main/resources/db/`, scripts Python em `scripts/`.
- **Fora do escopo dinâmico / não modificado:** ambiente de produção Render, banco PostgreSQL produtivo, contas reais de usuários, credenciais reais Google/Microsoft OIDC e base CSV nacional. Nenhuma alteração foi feita no código-fonte durante a auditoria.

---

## 3. Metodologia Utilizada

1. **Etapa 1 — Mapeamento de superfície de ataque:** inventário integral de 49 endpoints REST, papéis (`TUTOR`, `VETERINARIAN`), entidades JPA, fluxos de dados sensíveis e dependências resolvidas (`target/quarkus-app/quarkus-app-dependencies.txt`).
2. **Etapa 2 — Revisão estática dirigida (Code Review AppSec):** rastreamento de ponta a ponta de autenticação (HMAC/cookie/Bearer/OIDC), autorização (IDOR/mass assignment/rotas legadas), máquina de estados de atendimentos/financeiro, uploads, sanitização DOM/XSS, logs e configuração de infraestrutura.
3. **Etapa 3 — Validação prática controlada local:** execução da suíte de testes automatizados (47 testes Quarkus/REST Assured + 7 testes unitários JS em Node.js) e varreduras estáticas de padrões inseguros (segredos, sinks XSS, logs com PII, queries JPQL).
4. **Etapa 4 — Classificação CVSS 4.0 e plano de remediação:** pontuação justificada por métrica e organização em 5 fases priorizadas.

---

## 4. Arquitetura e Superfície de Ataque

```text
Navegador (index.html / user-home.html / vet-home.html)
   │  • Cookie BUSCAVET_SESSION (HttpOnly, SameSite=Lax) + localStorage (risco BV-AUD-008)
   │  • MapLibre GL JS 5.3.0 via unpkg.com (sem SRI — BV-AUD-013)
   │  • Chamadas externas diretas do browser: OpenFreeMap, OSRM (router.project-osrm.org)
   ▼
Proxy HTTPS (Render — X-Forwarded-For / X-Forwarded-Proto)
   ▼
Quarkus 4.0.1 REST API (/api/*) + Swagger/OpenAPI (/q/swagger-ui, /q/openapi)
   ├── Autenticação: HMAC-SHA256 interno (SessionTokenService) + RevokedSessions + OIDC Google/Microsoft
   ├── Legado sem auth: /api/veterinarians (CRUD), /api/establishments/reload, /api/vet-portal/public/.../service-requests
   ├── Core protegido: /api/tutor/*, /api/vet-portal/me/*, /api/service-requests/*, /api/notifications/*, /api/media/avatar/*
   └── Integrações de saída: Nominatim, Overpass (desabilitado por padrão), JWKS Google/Microsoft, SMTP (Jakarta Mail)
   ▼
PostgreSQL (prod, hibernate schema-management=update) | Base CSV em memória (48.276 registros)
```

---

## 5. Matriz de Endpoints e Permissões

O mapeamento completo dos **49 endpoints REST** (método, rota, autenticação, papel, proprietário, dados retornados/modificados, validações e riscos) encontra-se em `docs/security/ENDPOINT_SECURITY_MATRIX.md`.

---

## 6. Vulnerabilidades Confirmadas

---

### `BV-AUD-001` — Segredo HMAC-SHA256 de sessão com fallback hardcoded sem fail-fast em produção

- **Severidade:** CRÍTICA
- **CVSS 4.0:** `9.3` — `CVSS:4.0/AV:N/AC:L/AT:P/PR:N/UI:N/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N`
  - *Justificativa:* Explorável remotamente (`AV:N`) com baixa complexidade (`AC:L`) quando a variável de ambiente não é injetada (`AT:P`), sem autenticação (`PR:N`) nem interação (`UI:N`), causando comprometimento total de confidencialidade e integridade de qualquer conta (`VC:H/VI:H`).
- **Evidência:**
  - Arquivo: `src/main/resources/application.properties` — linha `56`:
    `buscavet.auth.jwt-secret=${BUSCAVET_JWT_SECRET:dev-only-change-in-production-min-32-chars-secret-key}`
  - Arquivo: `src/main/java/br/com/buscavet/application/service/SessionTokenService.java` — classe `SessionTokenService`, construtor, linhas `28–36`:
    ```java
    public SessionTokenService(
            @ConfigProperty(name = "buscavet.auth.jwt-secret") String secret, ...) {
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
    ```
- **Descrição técnica:** O segredo utilizado para assinar todos os tokens `BUSCAVET_SESSION` possui um valor padrão conhecido e público no repositório Git. Nem `application.properties` (`%prod`) nem `SessionTokenService` rejeitam o fallback padrão ou segredos com baixa entropia (< 32 bytes) no startup.
- **Cenário de exploração:** Caso um deploy no Render ou novo ambiente suba sem `BUSCAVET_JWT_SECRET` definida, o servidor aceitará silenciosamente tokens HMAC-SHA256 assinados com a chave pública do repositório para qualquer `accountId` sequencial (`1`, `2`, `3`...), assumindo qualquer conta de tutor ou veterinário.
- **Pré-requisitos:** Ambiente produtivo/homologação iniciado sem a variável `BUSCAVET_JWT_SECRET` sobrescrita (ou usando o valor default).
- **Impacto:** Account Takeover total de todas as contas da plataforma, leitura de chats/endereços/pets e manipulação de atendimentos e valores financeiros.
- **Reprodução controlada:** Iniciar a aplicação em perfil `prod` sem definir `BUSCAVET_JWT_SECRET` e observar que o boot conclui normalmente com status 200 em `/api/health/nearby` em vez de falhar na inicialização.
- **Correção recomendada:** Remover o fallback da propriedade raiz (`buscavet.auth.jwt-secret=${BUSCAVET_JWT_SECRET}`), restringir segredo de teste/dev exclusivamente a `%dev` e `%test`, e validar no `@PostConstruct`/construtor de `SessionTokenService` que em produção o segredo não é vazio, não contém valores padrão/placeholder e possui comprimento mínimo de 32 bytes (256 bits).
- **Teste de regressão:** Teste unitário garantindo que `SessionTokenService` lança `IllegalStateException` quando inicializado em perfil `prod` com segredo default, curto (< 32 bytes) ou placeholder.
- **Status:** **CORRIGIDA, MAS NÃO VALIDADA EM PRODUÇÃO** *(Auditoria original: Confirmada — corrigida na Fase 1 em 2026-12-28; ver `PHASE_1_REMEDIATION_REPORT.md`)*

---

### `BV-AUD-002` — CRUD legado `/api/veterinarians` exposto sem autenticação ou autorização

- **Severidade:** CRÍTICA
- **CVSS 4.0:** `9.1` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:N/VI:H/VA:H/SC:N/SI:N/SA:N`
  - *Justificativa:* Acesso público direto pela rede (`AV:N/AC:L/AT:N/PR:N/UI:N`), permitindo criação, adulteração completa e exclusão de registros persistidos (`VI:H/VA:H`).
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/VetResource.java` — classe `VetResource`, métodos `create`, `update`, `delete`, linhas `58–87`:
    ```java
    @POST public Response create(VetCreateRequest request, @Context UriInfo uriInfo) { ... }
    @PUT @Path("/{id}") public VetResponse update(@PathParam("id") long id, VetCreateRequest request) { ... }
    @DELETE @Path("/{id}") public Response delete(@PathParam("id") long id) { ... }
    ```
- **Descrição técnica:** O recurso legado `/api/veterinarians` não injeta `SessionAuthenticationService`, não exige cookie/Bearer e não valida papel nem propriedade do registro. Como `user-home.js` mescla resultados de `/api/veterinarians` no mapa da Área do Tutor (`fetchVeterinariansMerged`), registros adulterados ou injetados aparecem diretamente para tutores reais.
- **Cenário de exploração:** Um usuário anônimo pode criar perfis falsos de veterinários com telefones fraudulentos no mapa, alterar telefones/endereços de profissionais legítimos ou excluir toda a tabela `veterinarians` iterando IDs sequenciais.
- **Pré-requisitos:** Nenhum (acesso público à internet).
- **Impacto:** Fraude contra tutores (engenharia social via telefone/e-mail adulterado no mapa), perda total de integridade e disponibilidade da base legada de veterinários.
- **Reprodução controlada:** Em ambiente de teste local, enviar `POST /api/veterinarians` ou `DELETE /api/veterinarians/{id}` sem cookie `BUSCAVET_SESSION` nem header `Authorization` e observar resposta `201`/`204` em vez de `401`.
- **Correção recomendada:** Exigir autenticação e papel administrativo/proprietário em `POST`, `PUT` e `DELETE` de `VetResource` (ou desativar/restringir escrita legada com `410 Gone` / feature flag administrativa, preservando `GET` apenas se ainda necessário para leitura).
- **Teste de regressão:** Teste REST Assured verificando `401 Unauthorized` para chamadas anônimas em `POST/PUT/DELETE /api/veterinarians` e `403 Forbidden` para contas sem permissão.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida na Fase 1 em 2026-12-28; ver `PHASE_1_REMEDIATION_REPORT.md`)*

---

### `BV-AUD-003` — Rota legada `PATCH /api/vet-portal/me/service-requests/{requestId}/status` contorna máquina de estados e fechamento financeiro

- **Severidade:** ALTA
- **CVSS 4.0:** `8.5` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:L/UI:N/VC:N/VI:H/VA:N/SC:N/SI:H/SA:N`
  - *Justificativa:* Qualquer conta autenticada com papel `VETERINARIAN` (`PR:L`) pode violar integridade crítica do atendimento e dos valores financeiros (`VI:H/SI:H`) sem interação do tutor.
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/VetAccountResource.java` — método `updateStatus`, linhas `142–151`.
  - Arquivo: `src/main/java/br/com/buscavet/application/service/VetAccountManagementService.java` — método `updateServiceRequestStatus`, linhas `196–247`:
    ```java
    ServiceRequestStatus target = ServiceRequestStatus.fromStringOrLegacy(status);
    ...
    ServiceRequestItem updated = new ServiceRequestItem(..., target, existing.requestedAt(), existing.version());
    return ServiceRequestResponse.fromDomain(requestRepository.save(updated));
    ```
- **Descrição técnica:** O endpoint legado persiste diretamente qualquer status enviado no JSON sobre a mesma tabela `vet_service_requests`, ignorando completamente `ServiceRequestLifecycleService`:
  1. Ignora `canTransitionTo(...)` — permite pular `PENDING -> COMPLETED` ou **reabrir um atendimento `COMPLETED` para `IN_PROGRESS`/`ACCEPTED`/`PENDING`** (permitindo solicitar novos acréscimos após o fechamento!).
  2. Ignora a trava obrigatória de acréscimos pendentes (`countPendingByServiceRequestId`).
  3. Não calcula nem persiste `finalPrice`, não encerra `ServiceTravelSession`, não grava evento de auditoria em `service_request_events` e não notifica o tutor.
  4. Se `body` for `null` ou omitir `"status"`, `ServiceRequestStatus.fromStringOrLegacy(null)` força `PENDING`.
- **Cenário de exploração:** Um veterinário autenticado com acréscimos pendentes ou atendimento já encerrado envia `PATCH /api/vet-portal/me/service-requests/{id}/status` com `{"status": "COMPLETED"}` ou `{"status": "IN_PROGRESS"}` e burla integralmente o fechamento financeiro e a auditoria.
- **Pré-requisitos:** Conta autenticada com papel `VETERINARIAN` vinculada ao chamado.
- **Impacto:** Quebra da integridade financeira e auditável dos atendimentos, burla do bloqueio de conclusão e possibilidade de reabertura retroativa de chamados concluídos.
- **Reprodução controlada:** Em teste local, criar atendimento com acréscimo `PENDING` (onde `PATCH /api/service-requests/{id}/complete` retorna `409`) e chamar `PATCH /api/vet-portal/me/service-requests/{id}/status` com `{"status":"COMPLETED"}` → retorna `200` burlando o bloqueio.
- **Correção recomendada:** Remover ou delegar estritamente `updateServiceRequestStatus` para `ServiceRequestLifecycleService` (aceitando apenas transições válidas com todas as regras de negócio) ou desativar o endpoint legado (`410 Gone`) já que o frontend atual utiliza exclusivamente `/api/service-requests/{id}/{accept|reject|start|complete|cancel|no-show}`.
- **Teste de regressão:** Teste verificando que tentar pular estados, concluir com acréscimo pendente ou reabrir atendimento `COMPLETED` via rota legada é rejeitado (`409` ou `410`).
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida na Fase 1 em 2026-12-28; ver `PHASE_1_REMEDIATION_REPORT.md`)*

---

### `BV-AUD-004` — Rota legada `POST /api/vet-portal/public/profiles/{id}/service-requests` sem autenticação ou rate limiting

- **Severidade:** ALTA
- **CVSS 4.0:** `7.5` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:N/VI:L/VA:H/SC:N/SI:N/SA:N`
  - *Justificativa:* Endpoint público sem autenticação (`PR:N`), sem validação de pet/preço/modalidade e sem limite de taxa, gravando diretamente na tabela operacional `vet_service_requests`.
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/VetAccountResource.java` — método `requestService`, linhas `83–91`.
  - Arquivo: `src/main/java/br/com/buscavet/application/service/VetAccountManagementService.java` — método `createServiceRequest`, linhas `172–194`.
- **Descrição técnica:** Permite a qualquer agente anônimo criar registros ilimitados em `vet_service_requests` sem `tutorAccountId`, sem preço configurado e sem rate limiting, poluindo a fila real da Central de Chamados e métricas do veterinário (e causando crescimento descontrolado no PostgreSQL).
- **Cenário de exploração:** Um script anônimo envia milhares de requisições `POST /api/vet-portal/public/profiles/{id}/service-requests` contra veterinários cadastrados, inundando o painel com chamados falsos e degradando a disponibilidade do banco.
- **Pré-requisitos:** Nenhum (acesso público).
- **Impacto:** Spam/poluição de dados operacionais, distorção de KPIs (taxa de conversão) e esgotamento de recursos de banco.
- **Reprodução controlada:** Enviar `POST /api/vet-portal/public/profiles/{id}/service-requests` sem sessão autenticada com JSON mínimo (`tutorName`, `petName`) → retorna `201 Created` e o registro aparece no painel do veterinário.
- **Correção recomendada:** Exigir autenticação `TUTOR` e redirecionar todo fluxo para `POST /api/service-requests` (ou desativar a rota legada com `410 Gone`, atualizando o fallback em `VeterinarianProfileView.buildServiceRequestSection`).
- **Teste de regressão:** Teste verificando `401`/`410` em chamadas anônimas para `/api/vet-portal/public/profiles/{id}/service-requests`.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida na Fase 1 em 2026-12-28; ver `PHASE_1_REMEDIATION_REPORT.md`)*

---

### `BV-AUD-005` — Endpoint administrativo `POST /api/establishments/reload` público sem autenticação

- **Severidade:** ALTA
- **CVSS 4.0:** `7.5` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:N/VI:N/VA:H/SC:N/SI:N/SA:N`
  - *Justificativa:* Qualquer usuário anônimo na internet pode acionar recarga intensiva de disco/CPU/memória (48.276 registros CSV + reconstrução de 4.494 células espaciais) repetidamente (`VA:H`).
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/VeterinaryEstablishmentResource.java` — método `reload`, linhas `99–103`:
    ```java
    @POST
    @Path("/reload")
    public VeterinaryEstablishmentService.DatasetStatus reload() {
        return service.reloadDataset();
    }
    ```
- **Descrição técnica:** Operação puramente administrativa exposta sem autenticação, sem autorização por papel e sem debounce/rate limiting. Em um container com memória limitada (como instâncias Render), múltiplas chamadas concorrentes podem disparar picos de CPU/GC e OOM.
- **Cenário de exploração:** Chamadas concorrentes repetidas a `POST /api/establishments/reload` causam degradação severa ou queda do serviço para todos os usuários.
- **Pré-requisitos:** Nenhum.
- **Impacto:** Indisponibilidade da aplicação (DoS assimétrico de baixo custo).
- **Reprodução controlada:** Executar `POST /api/establishments/reload` sem cabeçalhos de autenticação → retorna `200 OK` e recarrega o CSV completo em memória.
- **Correção recomendada:** Exigir autenticação + papel `ADMIN` (ou token administrativo dedicado em header verificado em tempo constante) e aplicar cooldown mínimo entre recargas (ex.: 60s) + log de auditoria.
- **Teste de regressão:** Teste verificando `401 Unauthorized` para anônimo e `403 Forbidden` para usuários `TUTOR`/`VETERINARIAN` comuns.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida na Fase 1 em 2026-12-28; ver `PHASE_1_REMEDIATION_REPORT.md`)*

---

### `BV-AUD-006` — Bypass de Rate Limiting no login via `X-Forwarded-For` forjável e risco de OOM em memória

- **Severidade:** ALTA
- **CVSS 4.0:** `7.3` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:L/VA:H/SC:N/SI:N/SA:N`
  - *Justificativa:* Contorno trivial da proteção contra força bruta/credential stuffing e consumo ilimitado de heap via mapa sem limite de entradas.
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java` — método `resolveClientOrigin`, linhas `254–267`:
    ```java
    if (forwardedFor != null && !forwardedFor.isBlank()) {
        String first = forwardedFor.split(",")[0].trim();
        if (!first.isBlank()) return first;
    }
    ```
  - Arquivo: `src/main/java/br/com/buscavet/infrastructure/security/InMemoryLoginRateLimiter.java` — linhas `41–42`:
    `accountOriginBuckets` e `ipBuckets` são `ConcurrentHashMap` sem limite de capacidade nem rotina de limpeza periódica.
- **Descrição técnica:**
  1. `resolveClientOrigin` confia no **primeiro** valor do header `X-Forwarded-For`, que é controlado pelo cliente HTTP. Mesmo atrás do proxy do Render (que acrescenta o IP real ao final do cabeçalho), qualquer cliente pode enviar um IP sintético diferente no início de `X-Forwarded-For` a cada requisição e contornar tanto o bloqueio de 5 falhas (`email|origin`) quanto o limite de 25 falhas por IP.
  2. Como `quarkus.http.proxy.proxy-address-forwarding=true` já está ativo em `application.properties`, o Quarkus/Vert.x já popula `routingContext.request().remoteAddress().host()` a partir do proxy confiável — ler o primeiro item de `X-Forwarded-For` manualmente é redundante e vulnerável.
  3. Os dois `ConcurrentHashMap` em memória nunca removem buckets expirados que não voltem a ser consultados, permitindo crescimento ilimitado de RAM (OOM) sob ataques de enumeração/força bruta.
  4. Além disso, o rate limiting existe apenas em `/api/auth/login`, ausente em `/api/auth/register`, `/api/auth/oidc/exchange` e `/api/geocoding/search`.
- **Cenário de exploração:** Um atacante executa tentativas contínuas de credential stuffing alternando o valor do header `X-Forwarded-For`, sem nunca disparar `429 Too Many Requests`, enquanto preenche os mapas em memória da JVM.
- **Pré-requisitos:** Nenhum.
- **Impacto:** Força bruta contra senhas fracas (vide `BV-AUD-011`) e exaustão de memória (indisponibilidade).
- **Reprodução controlada:** Em teste local, enviar 10 tentativas inválidas para o mesmo e-mail em `POST /api/auth/login` variando o header `X-Forwarded-For` (`10.0.0.1`..`10.0.0.10`) e observar que todas retornam `401` sem atingir `429`.
- **Correção recomendada:** Remover leitura manual do primeiro item de `X-Forwarded-For` e utilizar exclusivamente `routingContext.request().remoteAddress().host()` (configurando proxies confiáveis) + adicionar limite secundário por conta independente de IP (com backoff suave sem lockout-DoS), migrar o armazenamento para cache com TTL/tamanho máximo (Caffeine) ou Redis distribuído em multi-instância, e estender rate limiting para `/api/auth/register` e `/api/geocoding/search`.
- **Teste de regressão:** Teste verificando que spoof de `X-Forwarded-For` não contorna o rate limit e que os buckets respeitam limite máximo de memória/expiração.
- **Status:** **CORRIGIDA, MAS NÃO VALIDADA EM PRODUÇÃO** *(Auditoria original: Confirmada — corrigida na Fase 1 em 2026-12-28; ver `PHASE_1_REMEDIATION_REPORT.md`)*

---

### `BV-AUD-007` — Open Redirect via URL externa arbitrária em `photoUrl` + ausência de validação de *magic bytes* e limpeza EXIF

- **Severidade:** ALTA
- **CVSS 4.0:** `7.1` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:L/UI:A/VC:L/VI:L/VA:N/SC:L/SI:L/SA:N`
  - *Justificativa:* Usuário autenticado (`PR:L`) pode cadastrar URL `https://` arbitrária em seu perfil público e gerar redirecionamento HTTP 307 sob o domínio confiável do BuscaVet, além de enviar payloads não-imagem mascarados como `data:image/png;base64,...`.
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/application/service/PhotoUrlValidator.java` — linhas `11–34`:
    `SAFE_HTTPS_URL_PATTERN` aceita qualquer `https://[^\s<>"']+$` sem allowlist de domínios; `SAFE_DATA_IMAGE_PATTERN` valida apenas prefixo regex sem decodificar nem inspecionar cabeçalhos binários (*magic bytes*).
  - Arquivo: `src/main/java/br/com/buscavet/infrastructure/persistence/...` + `src/main/java/br/com/buscavet/interfaces/rest/AvatarMediaResource.java` — linhas `133–135`:
    ```java
    if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
        return Response.temporaryRedirect(URI.create(trimmed)).build();
    }
    ```
- **Descrição técnica:**
  1. **Open Redirect & Rastreamento:** Qualquer veterinário pode salvar `photoUrl: "https://dominio-externo.exemplo/..."` no perfil público; qualquer acesso a `GET /api/media/avatar/vet/{id}` responde com `307 Temporary Redirect` para esse destino externo, possibilitando phishing usando links sob o domínio oficial do BuscaVet e captura de IP/User-Agent de visitantes do mapa.
  2. **Spoofing de conteúdo binário:** O backend não verifica os *magic bytes* reais do payload decodificado (PNG `89 50 4E 47`, JPEG `FF D8 FF`, WebP `RIFF....WEBP`) nem reprocessa a imagem no servidor.
  3. **Vazamento de metadados EXIF (LGPD):** Embora o frontend redimensione no `<canvas>` (`ImageResizer.js`), chamadas diretas à API com JPEG original preservam metadados EXIF (incluindo coordenadas GPS exatas da residência do tutor ou do celular onde a foto do pet foi tirada).
- **Cenário de exploração:** Um usuário malicioso cria perfil veterinário com `photoUrl` apontando para página externa maliciosa e distribui `https://<buscavet>/api/media/avatar/vet/{id}` como link aparentemente legítimo, ou envia arquivo não-imagem/JPEG com EXIF diretamente pela API.
- **Pré-requisitos:** Conta autenticada (tutor ou veterinário).
- **Impacto:** Phishing em domínio confiável (Open Redirect), rastreamento passivo de visitantes e exposição acidental de metadados EXIF/GPS em fotos.
- **Reprodução controlada:** Salvar `photoUrl: "https://example.com/test"` via `PUT /api/vet-portal/me/profile` e consultar `GET /api/media/avatar/vet/{id}` (sem seguir redirects) → retorna `307 Temporary Redirect` com `Location: https://example.com/test`. Enviar `data:image/png;base64,PGh0bWw+dGVzdDwvaHRtbD4=` → aceito com `200 OK`.
- **Correção recomendada:**
  1. Restringir URLs HTTPS externas em `PhotoUrlValidator` exclusivamente a uma allowlist de hosts OIDC confiáveis (`lh3.googleusercontent.com`, `graph.microsoft.com`) e apenas quando importadas pelo fluxo OIDC no backend (rejeitar URLs externas arbitrárias fornecidas pelo usuário nos DTOs).
  2. Nunca emitir `307 Redirect` para URLs arbitrárias em `AvatarMediaResource`.
  3. Validar *magic bytes* reais após `Base64.decode` e re-encodar a imagem via `ImageIO` (limitando dimensões máximas, ex.: 1024×1024), eliminando arquivos poliglotas e removendo integralmente metadados EXIF/GPS.
- **Teste de regressão:** Testes verificando rejeição (`400`) de `photoUrl` com URL externa arbitrária e de `data:image/png;base64,...` contendo bytes inválidos (não PNG).
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida na Fase 2 em 2026-12-28: allowlist estrita de hosts OIDC em `PhotoUrlValidator` e `AvatarMediaResource`, validação de magic bytes PNG/JPEG/WebP, remoção de metadados EXIF/tEXt/XMP e CSP `sandbox` em avatares)*

---

### `BV-AUD-008` — Exposição do token de sessão no corpo JSON e persistência em `localStorage`

- **Severidade:** ALTA
- **CVSS 4.0:** `6.9` — `CVSS:4.0/AV:N/AC:H/AT:N/PR:N/UI:A/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N`
  - *Justificativa:* Amplifica o impacto de qualquer futuro XSS ou comprometimento de script de terceiros (ex.: CDN `unpkg.com` sem SRI, `BV-AUD-013`) para sequestro imediato de sessão (`VC:H/VI:H`), anulando a proteção do atributo `HttpOnly` do cookie `BUSCAVET_SESSION`.
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java` — método `okWithSessionCookie`, linhas `270–279` (retorna `AuthResponse` contendo `token` em texto claro no JSON além do cookie `HttpOnly`).
  - Arquivo: `src/main/resources/META-INF/resources/js/main.js` — linhas `399, 615`:
    ```js
    if (data.token) {
        window.localStorage.setItem(TOKEN_KEY, data.token);
    }
    ```
- **Descrição técnica:** O frontend web opera integralmente com cookies (`credentials: "include"`), mas o endpoint de login/cadastro devolve o segredo da sessão no corpo JSON e `main.js` o grava em `localStorage` (`buscavet:auth-token`), tornando-o legível por qualquer JavaScript em execução na origem.
- **Cenário de exploração:** Em caso de comprometimento de dependência JS externa (ex.: `unpkg.com` sem SRI) ou extensão maliciosa/XSS, o script lê `localStorage.getItem("buscavet:auth-token")` e usa o token como `Authorization: Bearer` a partir de qualquer origem.
- **Pré-requisitos:** Execução de script na origem (ex.: comprometimento de CDN ou futuro XSS).
- **Impacto:** Roubo silencioso de sessão de tutores e veterinários por até 24 horas.
- **Reprodução controlada:** Realizar login via UI em `/`, abrir DevTools → Application → Local Storage e constatar que `buscavet:auth-token` contém o token HMAC completo em texto claro.
- **Correção recomendada:** Remover `localStorage.setItem(TOKEN_KEY, ...)` de `main.js` (e todas as referências residuais a `TOKEN_KEY` no frontend web) e omitir o campo `token` do corpo JSON para clientes browser (ou emitir Bearer apenas mediante cliente explícito/fluxo mobile separado).
- **Teste de regressão:** Verificação automatizada (Node/E2E) confirmando que `localStorage` não contém `buscavet:auth-token` após login ou cadastro.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida na Fase 2 em 2026-12-28: removida gravação/leitura de `buscavet:auth-token` em `localStorage` no frontend web, adicionado header `X-BuscaVet-Client: web` e omissão do campo `token` no JSON + `Cache-Control: no-store` para navegadores em `AuthResource`, mantendo cookie `HttpOnly`)*

---

### `BV-AUD-009` — Ausência global de cabeçalhos HTTP de segurança (CSP, HSTS, X-Frame-Options, Referrer-Policy, Permissions-Policy)

- **Severidade:** MÉDIA
- **CVSS 4.0:** `6.1` — `CVSS:4.0/AV:N/AC:L/AT:P/PR:N/UI:A/VC:L/VI:L/VA:N/SC:L/SI:L/SA:N`
- **Evidência:**
  - Varredura em todo `src/main/java` e `src/main/resources/application.properties`: inexistência de `ContainerResponseFilter` ou propriedades `quarkus.http.header.*`. Apenas `AvatarMediaResource` define `X-Content-Type-Options: nosniff`.
- **Descrição técnica:** Páginas HTML e respostas REST são servidas sem `Content-Security-Policy`, `Strict-Transport-Security`, `X-Frame-Options` (proteção contra clickjacking), `Referrer-Policy`, `Permissions-Policy` e `X-Content-Type-Options: nosniff` global.
- **Cenário de exploração:** Clickjacking sobre fluxos sensíveis (ex.: aprovação de acréscimo ou cancelamento de atendimento em iframe), downgrade HTTP ou ausência de contenção em camada de defesa em profundidade contra XSS.
- **Pré-requisitos:** Interação do usuário com página maliciosa.
- **Impacto:** Redução significativa da defesa em profundidade no navegador.
- **Reprodução controlada:** Inspecionar cabeçalhos HTTP de `GET /` e `GET /vet-home.html` → ausência dos 6 cabeçalhos citados.
- **Correção recomendada:** Adicionar filtro HTTP (`SecurityHeadersFilter`) ou configuração `quarkus.http.header.*` definindo `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy: geolocation=(self), camera=(), microphone=()`, `Strict-Transport-Security` (em `%prod`) e `Content-Security-Policy` restritiva (removendo scripts inline de tema para arquivo externo dedicado, evitando `unsafe-inline`).
- **Teste de regressão:** Teste REST Assured validando presença e valores de todos os cabeçalhos de segurança em páginas HTML e endpoints `/api/*`.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida na Fase 2 em 2026-12-28: script inline extraído para `/js/theme-init.js` nas 3 páginas HTML e cabeçalhos globais `CSP` sem `unsafe-inline` em `script-src`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy`, `Permissions-Policy` e `HSTS` em `%prod` via `SecurityHeadersFilter`)*

---

### `BV-AUD-010` — `Dockerfile` clona código diretamente do GitHub em tempo de build e `pom.xml` empacota H2/SmallRye JWT em produção

- **Severidade:** MÉDIA
- **CVSS 4.0:** `6.3` — `CVSS:4.0/AV:N/AC:H/AT:P/PR:H/UI:N/VC:L/VI:H/VA:L/SC:N/SI:N/SA:N`
- **Evidência:**
  - Arquivo: `Dockerfile`, linhas `2–12`:
    ```dockerfile
    RUN apt-get update && apt-get install -y git
    RUN git clone https://github.com/LeynnerRoque/buscavet.git .
    RUN mvn clean package -DskipTests
    ```
  - Arquivo: `pom.xml`, linhas `51–54, 67–74` (`quarkus-jdbc-h2`, `quarkus-smallrye-jwt` e `quarkus-smallrye-jwt-build` em escopo `compile` em vez de `test`/removidos).
  - Arquivo: `.github/workflows/ci.yml`, linhas `1–25` (sem permissões mínimas explícitas, ações não pinadas por SHA, sem SAST/SCA/secret scan).
- **Descrição técnica:** O `Dockerfile` ignora o contexto local do commit revisado/testado e clona a branch padrão remota via `git clone`, quebrando a rastreabilidade de build (SLSA / supply chain) e pulando testes (`-DskipTests`). Além disso, `com.h2database:h2:2.5.252` é empacotado no artefato final de produção (`target/quarkus-app/lib/`).
- **Cenário de exploração:** Um commit não revisado ou comprometimento de branch remota entra silenciosamente na imagem Docker mesmo ao reconstruir uma tag anterior; além disso, dependências desnecessárias ampliam a superfície de CVEs em produção.
- **Pré-requisitos:** Processo de build/deploy via Docker.
- **Impacto:** Quebra de integridade da cadeia de build, impossibilidade de rollback confiável por imagem e superfície de ataque desnecessária.
- **Reprodução controlada:** Inspecionar `Dockerfile:9` e `target/quarkus-app/quarkus-app-dependencies.txt:5` (`com.h2database:h2::jar:2.5.252`).
- **Correção recomendada:** Substituir `git clone` por `COPY` do contexto local com `.dockerignore`, fixar digest SHA-256 das imagens base, limpar cache `apt`, mover `quarkus-jdbc-h2` para `<scope>test</scope>`, remover `quarkus-smallrye-jwt*` se não utilizados, e adicionar Gitleaks/Trivy/Semgrep + `permissions: contents: read` no CI.
- **Teste de regressão:** Validação no CI garantindo build hermético sem `git clone` e ausência de `h2-*.jar` no `target/quarkus-app/lib/`.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida em 2026-12-28: `Dockerfile` hermético sem `git clone` com `HEALTHCHECK` e `.dockerignore` corrigido; `quarkus-jdbc-h2` movido para `<scope>test</scope>` confirmado ausente em `target/quarkus-app/lib/`; extensão `quarkus-smallrye-jwt` removida do `pom.xml`; CI endurecido com `permissions: contents: read`, testes Node.js, Gitleaks e Trivy)*

---

### `BV-AUD-011` — Política de senhas fraca (mínimo 6 caracteres), ausência de verificação de e-mail/recuperação e enumeração no cadastro

- **Severidade:** MÉDIA
- **CVSS 4.0:** `5.5` — `CVSS:4.0/AV:N/AC:L/AT:P/PR:N/UI:N/VC:L/VI:L/VA:N/SC:N/SI:N/SA:N`
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/application/service/AuthService.java` — método `register`, linhas `78–103`:
    ```java
    if (request.password().length() < 6) { throw new BadRequestException("A senha deve ter pelo menos 6 caracteres"); }
    ...
    if (accountRepository.findByEmail(normalizedEmail).isPresent()) {
        throw new BadRequestException("Não foi possível concluir o cadastro com este e-mail");
    }
    ```
  - Linha `86`: `privacyNoticeAccepted` é exigido apenas para `TUTOR`, não para `VETERINARIAN`.
- **Descrição técnica:**
  1. Aceita senhas de 6 caracteres (ex.: `123456`), abaixo do mínimo OWASP ASVS 2.1.1 (8–12+ caracteres) e sem bloqueio de senhas comuns.
  2. Não há verificação de posse de e-mail no cadastro local (`EMAIL`) nem fluxo de redefinição segura de senha.
  3. A mensagem específica de erro quando o e-mail já existe permite enumerar contas cadastradas (especialmente combinado à ausência de rate limit em `/api/auth/register`).
- **Cenário de exploração:** Atacante enumera e-mails válidos de tutores/veterinários via `POST /api/auth/register` e realiza ataques de dicionário contra senhas curtas (ou ocupa o e-mail de terceiros antes do dono legítimo).
- **Pré-requisitos:** Nenhum.
- **Impacto:** Comprometimento facilitado de contas com senhas fracas e enumeração de base de usuários (privacidade).
- **Reprodução controlada:** Registrar conta com senha `"123456"` → `200 OK`; repetir o mesmo e-mail → `400` confirmando existência da conta.
- **Correção recomendada:** Elevar mínimo de senha para 10–12 caracteres (bloqueando senhas triviais), adicionar rate limiting em `/api/auth/register`, exigir `privacyNoticeAccepted` para ambos os papéis (LGPD), e planejar verificação de e-mail + recuperação de senha com token de uso único e curta validade.
- **Teste de regressão:** Teste verificando rejeição (`400`) para senhas < 10 caracteres e rate limit em `/api/auth/register`.
- **Status:** **MITIGADA** *(Auditoria original: Confirmada — mitigada em 2026-12-28: mínimo elevado para 10 caracteres + letras/números + blocklist de senhas fracas em `AuthService`/`index.html`/i18n e rate limiting em `POST /api/auth/register` via Caffeine; verificação de posse de e-mail e fluxo de recuperação de senha permanecem como evolução de produto)*

---

### `BV-AUD-012` — Validação opcional de `state` e `nonce` em `POST /api/auth/oidc/exchange` (risco de replay de ID Token)

- **Severidade:** MÉDIA
- **CVSS 4.0:** `5.3` — `CVSS:4.0/AV:N/AC:H/AT:P/PR:N/UI:N/VC:H/VI:L/VA:N/SC:N/SI:N/SA:N`
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java` — método `exchangeOidc`, linhas `89–104`:
    `if (stateCookie != null && !stateCookie.isBlank()) { ... }` (validação pulada quando o cookie não é enviado).
  - Arquivo: `src/main/java/br/com/buscavet/infrastructure/security/JwksOidcIdTokenVerifier.java` — linhas `164–170`:
    `if (expectedNonce != null && !expectedNonce.isBlank()) { ... }` (validação pulada quando `nonce` é omitido no payload).
- **Descrição técnica:** Embora a assinatura JWKS, `iss`, `aud`, `exp`, `iat` e `email_verified` sejam corretamente verificados, o endpoint `/api/auth/oidc/exchange` aceita um ID Token sem exigir `state` nem `nonce` quando o cliente simplesmente omite ambos, e não mantém cache anti-replay (`jti`/hash do ID Token).
- **Cenário de exploração:** Se um ID Token OIDC ainda dentro do período de validade vazar em logs/proxy/cliente, pode ser reapresentado repetidamente em `/api/auth/oidc/exchange` para gerar novas sessões `BUSCAVET_SESSION` mesmo após logout.
- **Pré-requisitos:** Obtenção de um ID Token válido emitido para o `client_id` do BuscaVet.
- **Impacto:** Reutilização (replay) de tokens OIDC para geração de sessões não autorizadas.
- **Reprodução controlada:** Em `OidcExchangeSecurityTest`, enviar um ID Token assinado válido duas vezes seguidas sem cookie `BUSCAVET_OIDC_STATE` e sem `nonce` → ambas emitem nova sessão `200 OK`.
- **Correção recomendada:** Caso `/api/auth/oidc/exchange` seja mantido para clientes externos, registrar cache anti-replay por `(provider, jti/sha256(token))` até `exp` e exigir `nonce` vinculado a cookie `HttpOnly` gerado pelo servidor; caso apenas o fluxo web `/oidc/{provider}/start` seja utilizado em produção, desabilitar `/oidc/exchange` por configuração.
- **Teste de regressão:** Teste verificando que reapresentação do mesmo ID Token retorna `401 Unauthorized`.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida em 2026-12-28: cache anti-replay Caffeine por `provider + jti/SHA-256` em `JwksOidcIdTokenVerifier`, validado com teste de replay retornando `401` em `OidcExchangeSecurityTest`)*

---

### `BV-AUD-013` — Dependência externa de CDN (`unpkg.com`) sem Subresource Integrity (SRI)

- **Severidade:** MÉDIA
- **CVSS 4.0:** `5.4` — `CVSS:4.0/AV:N/AC:H/AT:P/PR:N/UI:P/VC:H/VI:H/VA:N/SC:N/SI:N/SA:N`
- **Evidência:**
  - `src/main/resources/META-INF/resources/index.html` (linhas `40, 42`), `user-home.html` (linhas `39, 41`), `vet-home.html` (linhas `40, 42`):
    `<script src="https://unpkg.com/maplibre-gl@5.3.0/dist/maplibre-gl.js"></script>` (sem `integrity` nem `crossorigin="anonymous"`).
- **Descrição técnica:** O JavaScript e CSS do MapLibre são carregados diretamente de CDN de terceiros sem verificação criptográfica de integridade (SRI).
- **Cenário de exploração:** Um comprometimento de CDN ou DNS/MITM em `unpkg.com` injeta JavaScript arbitrário em todas as páginas autenticadas (`user-home.html`, `vet-home.html`), com acesso total ao DOM e ao `localStorage` (`BV-AUD-008`).
- **Pré-requisitos:** Comprometimento da CDN externa.
- **Impacto:** Execução arbitrária de JavaScript no navegador de todos os usuários.
- **Reprodução controlada:** Inspecionar tags `<script>` e `<link>` nas 3 páginas HTML → ausência de `integrity="sha384-..."`.
- **Correção recomendada:** Adicionar `integrity="sha384-..."` e `crossorigin="anonymous"` (ou empacotar os arquivos estáticos do MapLibre 5.3.0 localmente em `META-INF/resources/vendor/`).
- **Teste de regressão:** Verificação estática no CI rejeitando tags `<script src="https://...">` sem `integrity`.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida em 2026-12-28: hashes `integrity="sha384-..."` reais e `crossorigin="anonymous"` aplicados ao MapLibre 5.3.0 JS/CSS em `index.html`, `user-home.html` e `vet-home.html`, com verificação automatizada em `security-frontend.test.mjs`)*

---

### `BV-AUD-014` — Exposição pública de Swagger UI/OpenAPI e `hibernate-orm.schema-management=update` em produção

- **Severidade:** MÉDIA
- **CVSS 4.0:** `5.3` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:N/VA:L/SC:N/SI:N/SA:N`
- **Evidência:**
  - Arquivo: `src/main/resources/application.properties`:
    - Linha `11`: `quarkus.hibernate-orm.schema-management.strategy=update` (sem override em `%prod`).
    - Linha `26`: `quarkus.swagger-ui.always-include=true` (sem override em `%prod`).
- **Descrição técnica:** A documentação interativa Swagger UI fica exposta em produção facilitando o reconhecimento imediato de rotas internas/legadas; e o Hibernate `update` em produção aplica alterações DDL automáticas sem controle versionado (Flyway/Liquibase), aumentando o risco de travas ou inconsistências de schema e ausência de Foreign Keys na maioria das tabelas.
- **Cenário de exploração:** Atacante consulta `/q/openapi` em produção e obtém mapa exato de todas as rotas legadas não autenticadas (`BV-AUD-002`, `BV-AUD-004`, `BV-AUD-005`).
- **Pré-requisitos:** Nenhum.
- **Impacto:** Reconhecimento facilitado da superfície de ataque e risco operacional/integridade no PostgreSQL produtivo.
- **Reprodução controlada:** Acessar `GET /q/openapi` e `GET /q/swagger-ui` → acessível publicamente.
- **Correção recomendada:** Definir `%prod.quarkus.swagger-ui.enable=false` (ou remover `always-include=true` em prod), adotar Flyway/Liquibase com `%prod.quarkus.hibernate-orm.schema-management.strategy=validate` e formalizar Foreign Keys nas tabelas operacionais.
- **Teste de regressão:** Verificar em perfil `prod` que `/q/swagger-ui` não é servido publicamente.
- **Status:** **MITIGADA** *(Auditoria original: Confirmada — Swagger UI desabilitado em produção via `quarkus.swagger-ui.always-include=false` em `application.properties`, mantido apenas em `%dev`; adoção de Flyway com `schema-management=validate` + Foreign Keys no PostgreSQL permanece pendente de execução em homologação)*

---

### `BV-AUD-015` — Exposição contínua de fotos privadas de tutor/pet e listagem pública sem paginação de dados de contato de veterinários (LGPD)

- **Severidade:** MÉDIA
- **CVSS 4.0:** `5.3` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:N/UI:N/VC:L/VI:N/VA:N/SC:N/SI:N/SA:N`
- **Evidência:**
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/AvatarMediaResource.java` — linhas `101–127` (`isVetSharingRequestWithTutor` e `getPetAvatar` liberam foto privada do tutor/pet mesmo para chamados `REJECTED`, `EXPIRED` ou `CANCELLED` antes do aceite).
  - Arquivo: `src/main/java/br/com/buscavet/interfaces/rest/VetAccountResource.java` — linhas `56–67` (`GET /api/vet-portal/public/profiles` retorna todos os registros sem paginação via `profileRepository.findAll()`, expondo `email` e `telefone` de todos os veterinários em uma única chamada pública).
- **Descrição técnica:**
  1. Um veterinário que nunca aceitou (ou recusou) um chamado mantém acesso permanente às fotos privadas do tutor e do pet vinculados.
  2. Um scraper anônimo consegue extrair 100% da base de e-mails e telefones de veterinários em uma única requisição `GET /api/vet-portal/public/profiles` (além de sobrecarga quando a base crescer).
- **Cenário de exploração:** Extração em massa de dados de contato de profissionais para spam/phishing ou acesso contínuo a fotos privadas de tutores após recusa de atendimento.
- **Pré-requisitos:** Nenhum para listagem pública; conta veterinária com chamado histórico para fotos.
- **Impacto:** Violação do princípio da minimização e necessidade (LGPD) e risco de scraping em massa.
- **Reprodução controlada:** Chamar `GET /api/vet-portal/public/profiles` sem parâmetros → retorna todos os perfis com `email` e `telefone`; chamar `GET /api/media/avatar/tutor/{id}` como vet após rejeitar chamado → retorna `200 OK`.
- **Correção recomendada:** Restringir `AvatarMediaResource` a chamados com `hasConfirmedVetAcceptance()` (ou em aberto), paginar `GET /api/vet-portal/public/profiles` com limite máximo (ex.: 50) e mascarar/exigir autenticação para exibir telefone/e-mail direto quando aplicável.
- **Teste de regressão:** Teste verificando `403` ao acessar avatar de tutor/pet de chamado recusado/expirado e limite de paginação na busca pública.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida em 2026-12-28: `AvatarMediaResource` revoga imediatamente acesso do vet às fotos privadas do tutor/pet quando chamado é `REJECTED`/`EXPIRED`/`CANCELLED` pré-aceite, e `GET /api/vet-portal/public/profiles` aplica paginação com `limit` padrão 50 e teto 100)*

---

### `BV-AUD-016` — Exposição de e-mail pessoal (PII) em logs de envio e ausência de `checkserveridentity` explícito no SMTP

- **Severidade:** BAIXA
- **CVSS 4.0:** `3.7` — `CVSS:4.0/AV:L/AC:H/AT:P/PR:L/UI:N/VC:L/VI:N/VA:N/SC:N/SI:N/SA:N`
- **Evidência:**
  - `src/main/java/br/com/buscavet/infrastructure/mail/SmtpEmailSenderAdapter.java` — linha `83`:
    `log.info("Mail send via Jakarta Mail to={} host={} port={}", message.to(), host, port);`
  - `src/main/java/br/com/buscavet/infrastructure/mail/EmailOutboxWorker.java` — linha `60`:
    `log.warn("Failed to send email to {}", item.recipientEmail, ex);`
  - `SmtpEmailSenderAdapter.java` — linhas `44–52`: habilita STARTTLS, mas não define explicitamente `mail.smtp.ssl.checkserveridentity=true`.
- **Descrição técnica:** E-mails de usuários são registrados em texto claro em logs operacionais (e na mensagem de exceção). Ademais, a verificação explícita do hostname no certificado TLS do servidor SMTP deve ser garantida por configuração.
- **Cenário de exploração:** Acesso a agregadores de logs (ex.: Render logs) expõe lista de e-mails de clientes; em rede comprometida, STARTTLS sem verificação explícita de hostname aumenta risco de MITM.
- **Pré-requisitos:** Acesso aos logs ou posição MITM entre backend e SMTP.
- **Impacto:** Exposição desnecessária de PII em logs (LGPD).
- **Reprodução controlada:** Inspecionar saída de log durante envio ou falha de e-mail no `EmailOutboxWorker`.
- **Correção recomendada:** Substituir `message.to()`/`recipientEmail` nos logs por `outboxId` ou hash parcial (como já é feito em `InMemoryLoginRateLimiter.hashForLog`) e adicionar `props.put("mail.smtp.ssl.checkserveridentity", "true")`.
- **Teste de regressão:** Verificação estática/unitária assegurando que logs de e-mail não imprimem endereços em texto puro.
- **Status:** **CORRIGIDA E VALIDADA** *(Auditoria original: Confirmada — corrigida em 2026-12-28: e-mails substituídos por hash SHA-256 truncado / `outboxId` / `idempotencyKey` em `SmtpEmailSenderAdapter` e `EmailOutboxWorker`, e `mail.smtp.ssl.checkserveridentity=true` habilitado e testado em `SmtpEmailSenderAdapterSecurityTest`)*

---

### `BV-AUD-017` — Auto-habilitação irrestrita do papel `VETERINARIAN` via `POST /api/auth/roles` sem verificação de CRMV

- **Severidade:** BAIXA (Alto risco de negócio / confiança na plataforma)
- **CVSS 4.0:** `4.3` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:L/UI:N/VC:N/VI:L/VA:N/SC:N/SI:N/SA:N`
- **Evidência:**
  - `src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java` — linhas `136–143`.
  - `src/main/java/br/com/buscavet/application/service/AuthService.java` — método `enableRole`, linhas `371–425`.
- **Descrição técnica:** Qualquer usuário cadastrado como `TUTOR` pode enviar `POST /api/auth/roles` com `{"role":"VETERINARIAN"}` e imediatamente publicar um perfil profissional no mapa sem validação de formato/situação de CRMV ou fluxo de verificação profissional.
- **Cenário de exploração:** Usuário não habilitado promove sua conta para `VETERINARIAN` e publica perfil com CRMV fictício visível a tutores.
- **Pré-requisitos:** Conta autenticada como Tutor.
- **Impacto:** Risco reputacional, regulatório e de segurança clínica caso perfis não verificados aceitem atendimentos.
- **Reprodução controlada:** Com cookie de conta apenas `TUTOR`, enviar `POST /api/auth/roles` `{"role":"VETERINARIAN"}` → retorna `200 OK` com papel `VETERINARIAN` habilitado.
- **Correção recomendada:** Validar formato oficial do CRMV (`CRMV-UF NNNNN`), diferenciar perfis `UNVERIFIED`/`VERIFIED` na UI pública e implementar fluxo de validação documental antes de listar profissionais como verificados.
- **Teste de regressão:** Teste de validação de CRMV e de status de verificação profissional no perfil público.
- **Status:** **Confirmada**

---

## 7. Vulnerabilidades Potenciais e Melhorias Preventivas

### `BV-AUD-018` — Falta de limite de frequência e sanidade em atualizações de localização/ETA (`ServiceTravelService`) e ausência de exclusão de conta (LGPD)

- **Severidade:** MÉDIA (Potencial / Conformidade LGPD)
- **CVSS 4.0:** `4.3` — `CVSS:4.0/AV:N/AC:L/AT:N/PR:L/UI:N/VC:N/VI:L/VA:L/SC:N/SI:N/SA:N`
- **Evidência:**
  - `src/main/java/br/com/buscavet/application/service/ServiceTravelService.java` (`updateLocation`, `updateEta`) — sem rate limit específico por atendimento e sem validação de salto geográfico implausível.
  - `AuthResource.java` / `TutorResource.java` / `VetAccountResource.java` — ausência de endpoint de exclusão/anonimização de conta (`DELETE /api/auth/me`). `DELETE /api/vet-portal/me/profile` remove apenas `vet_profiles`, deixando dados pessoais em `vet_accounts`, `vet_service_requests`, `service_chat_messages`, `user_notifications` e `email_outbox`.
- **Status:** **Potencial, necessita validação de requisitos de produto e política jurídica de retenção (LGPD)**.

### `BV-AUD-019` — Uso de `hibernate-core 8.0.0.CR2` (Candidate Release) em runtime (Informativa)

- **Severidade:** INFORMATIVA
- **Evidência:** `target/quarkus-app/quarkus-app-dependencies.txt:167` — `org.hibernate.orm:hibernate-core::jar:8.0.0.CR2` (trazido transitivamente pelo `quarkus-bom 4.0.1`).
- **Recomendação:** Acompanhar atualizações patch do Quarkus 4.x (`4.0.2+`) assim que migrar para Hibernate 8 GA, rodando Trivy/OWASP Dependency-Check no CI.
- **Status:** **Informativa**

---

## 8. Controles de Segurança Confirmados como Eficazes

Para precisão técnica, os seguintes controles foram **efetivamente testados e confirmados como funcionando**:

- **Isolamento multicontas no Chat e Atendimentos:** `ServiceChatService`, `ServiceRequestLifecycleService`, `ServiceTravelService`, `ServiceReviewService` e `ServiceRequestPriceAdjustmentService` validam estritamente `tutorAccountId` / `vetAccountId` no servidor (`403` para terceiros, `401` para anônimos).
- **Integridade financeira de precificação e acréscimos (fluxo principal `/api/service-requests`):** Snapshot imutável de `originalPrice`, bloqueio de conclusão com pendências (`409`), cálculo exclusivo no backend de `finalPrice`, controle de concorrência (`synchronized` + `@Version`) e imutabilidade após `COMPLETED` (ressalvada a rota legada `BV-AUD-003`).
- **Privacidade de endereço domiciliar:** Endereço completo, notas de acesso e coordenadas exatas ficam mascarados para o veterinário enquanto o chamado está `PENDING` e após recusa/expiração.
- **Privacidade de notificações de chat:** `ServiceChatService` nunca inclui o texto da mensagem no payload de notificação nem envia e-mail de chat.
- **Proteção contra SQL/JPQL Injection:** Todas as consultas JPA/Panache e scripts Python (`migrate_csv_to_postgres.py`) utilizam exclusivamente parâmetros vinculados (`?1`, `:param`, `%(col)s`). Nenhuma concatenação insegura de entrada do usuário em SQL/JPQL foi encontrada.
- **Proteção contra XSS no DOM:** Todos os pontos de renderização de dados dinâmicos no frontend utilizam `textContent` e criação segura via DOM (`document.createElement`); os 3 usos de `innerHTML` encontrados recebem apenas strings estáticas constantes. `EmailTemplateRenderer` escapa todas as variáveis com `escapeHtml()`.
- **Revogação de sessão no logout e validação unificada Cookie + Bearer:** `SessionAuthenticationService` rejeita cookies/tokens revogados em `revoked_sessions` e bloqueia divergência entre Cookie e `Authorization: Bearer` (`401`).
- **Segurança de senhas armazenadas e OIDC JWKS:** Senhas armazenadas com BCrypt (`BcryptUtil`) e nunca registradas em logs; verificação JWKS em `JwksOidcIdTokenVerifier` restringe algoritmos a `RS*/ES*`, bloqueia `alg=none`/HS256, valida `iss`, `aud`, `exp`, `nbf`, `iat` e `email_verified`, e impede vinculação indevida por igualdade de e-mail entre provedores distintos.
- **CORS:** Configurado no formato oficial Quarkus 4 sem wildcard `*` com credenciais.

---

## 9. Resultados dos Testes

Os detalhes completos dos 15 cenários práticos, testes executados (`47/47` Maven/Quarkus + `7/7` Node.js + varreduras estáticas) e lacunas de ferramentas constam em `docs/security/SECURITY_TEST_RESULTS.md`.

---

## 10. Análise Técnica de Privacidade e LGPD

> *Nota:* Os itens abaixo representam **avaliação técnica de controles de dados pessoais**, não parecer jurídico formal.

| Princípio / Requisito LGPD | Situação Técnica Atual | Achado Relacionado |
|---|---|---|
| **Minimização de dados** | Coleta não pede CPF (positivo), porém `/api/vet-portal/public/profiles` retorna lista integral sem paginação com e-mail/telefone de todos os veterinários; logs SMTP registram e-mail em claro. | `BV-AUD-015`, `BV-AUD-016` |
| **Consentimento / Transparência** | `privacyNoticeAccepted` é exigido no cadastro de `TUTOR`, mas **não** no cadastro de `VETERINARIAN`. | `BV-AUD-011` |
| **Controle de acesso e localização** | Endereço domiciliar oculto antes do aceite e coordenadas GPS de trajeto encerradas na chegada (positivo). Fotos de tutor/pet permanecem acessíveis a vet mesmo após recusa/expiração do chamado; uploads diretos pela API não removem EXIF/GPS. | `BV-AUD-007`, `BV-AUD-015` |
| **Direito de eliminação / portabilidade (Art. 18)** | Não existe fluxo técnico de exclusão/anonimização completa de conta (`vet_accounts`, chats, notificações, outbox) nem exportação de dados do titular. | `BV-AUD-018` |
| **Segurança no armazenamento/transmissão** | Cookie `Secure` em prod, BCrypt e revogação de sessão (positivo); pendente remoção de token em `localStorage`, fail-fast do segredo HMAC, cabeçalhos de segurança e verificação explícita de hostname SMTP. | `BV-AUD-001`, `BV-AUD-008`, `BV-AUD-009`, `BV-AUD-016` |
| **Retenção de dados** | Não existe política automatizada de expurgo/retenção para `email_outbox`, `user_notifications` e `service_chat_messages`. | `BV-AUD-018` |

---

## 11. Dependências e Cadeia de Suprimentos

| Componente | Versão Resolvida | Situação / Risco Observado |
|---|---|---|
| Quarkus BOM | `4.0.1` | Versão recente; monitorar patches `4.0.x`. |
| Hibernate ORM | `8.0.0.CR2` | **Candidate Release** transitivo (`BV-AUD-019`). |
| PostgreSQL JDBC | `42.7.14` | Versão atualizada. |
| Netty | `4.2.20.Final` | Versão atualizada. |
| Jackson | `3.1.8` / `2.21` | Versão atualizada. |
| jose4j | `0.9.7` | Versão atualizada. |
| H2 Database | `2.5.252` | **Escopo incorreto (`compile` em vez de `test`) — empacotado em produção** (`BV-AUD-010`). |
| SmallRye JWT | `5.0.0` | **Não utilizado (`enabled=false`), mas empacotado em produção** (`BV-AUD-010`). |
| MapLibre GL JS | `5.3.0` (unpkg.com) | **Carregado sem SRI (`integrity`)** (`BV-AUD-013`). |
| GitHub Actions | `checkout@v5`, `setup-java@v5` | Tags mutáveis sem SHA pinning e sem jobs SAST/SCA/Gitleaks (`BV-AUD-010`). |

*Observação:* Varredura automatizada de banco CVE (Trivy / OWASP Dependency-Check / OSV-Scanner) **não foi executada localmente** por ausência dessas ferramentas instaladas nesta máquina (ver Seção 13).

---

## 12. Plano de Correção Priorizado

O roteiro detalhado em 5 fases (arquivos afetados, alteração exata, risco de regressão, dependências e testes necessários) encontra-se em `docs/security/REMEDIATION_PLAN.md`.

---

## 13. Limitações da Auditoria e Itens Não Validados

Para total transparência técnica:

1. **Ferramentas externas de varredura indisponíveis localmente:** `trivy`, `semgrep`, `gitleaks`, `osv-scanner` e `OWASP ZAP` não estão instalados neste ambiente Windows. Portanto, **não houve varredura automática de CVEs em dependências transitivas/camadas Docker nem scan DAST automatizado**.
2. **Infraestrutura real de produção não testada:** Configurações vivas no painel do Render (variáveis de ambiente reais, TLS, regras de firewall, privilégios do usuário PostgreSQL em produção, backups/restore `pg_dump` e conectividade real com SMTP Gmail) não foram acessadas.
3. **OIDC real (Google / Microsoft):** O fluxo completo com provedores reais em HTTPS não pôde ser testado neste ambiente local (validado apenas o verificador criptográfico JWKS com chaves sintéticas locais via `OidcExchangeSecurityTest`).
4. **Testes de carga / resiliência em escala:** Não foram executados testes de stress ou negação de serviço conforme restrição explícita da auditoria.
