# BuscaVet — Calendário e Agendamento de Consultas

Documentação técnica completa do sistema compartilhado de calendário, agendamento de consultas, bloqueios manuais, janela de desistência, confirmação automática definitiva e registro estruturado de ocorrências, integrado ao módulo de atendimentos do BuscaVet.

---

## 1. Arquitetura e Integração com o Módulo de Atendimentos Existente

A solução evolui diretamente a arquitetura hexagonal existente (Ports & Adapters), sem criar um sistema paralelo de agendamentos nem duplicar autenticação, notificações, chat, deslocamento ou precificação:

- **Domínio (`br.com.buscavet.domain`)**:
  - `ServiceRequestStatus`: máquina de estados ampliada com `CONFIRMED` (confirmação definitiva após o término do prazo de desistência) e `DECLINED` (desistência formal do veterinário dentro do prazo).
  - `ServiceRequestItem`: ampliado com `acceptedAt`, `declineDeadline`, `declinedAt` e `declineReason`, mantendo compatibilidade retroativa com registros legados.
  - `VetScheduleBlock`: entidade de domínio para bloqueios manuais na agenda do veterinário.
  - `ScheduleOccurrence` + `ScheduleOccurrenceType`: registro estruturado e auditável de recusas, desistências, cancelamentos e ausências (sem aplicação automática de multas ou cobranças financeiras).
  - `NotificationType`: novos tipos `SCHEDULE_REQUESTED`, `SCHEDULE_CONFIRMED`, `SCHEDULE_DECLINED_BY_VET` e `SCHEDULE_EXPIRED`.
- **Aplicação (`br.com.buscavet.application`)**:
  - `SchedulePolicyConfig`: configuração centralizada em `application.properties` (`buscavet.schedule.*`) para janelas de desistência (4h / 8h / 12h), limiares de antecedência (24h / 72h), margem de deslocamento domiciliar (30 min), expiração de solicitações pendentes (24h) e janela de cancelamento próximo ao início (6h).
  - `ServiceRequestLifecycleService`: estendido com `Clock` injetável/controlável, locks por veterinário (`vetScheduleLocks`) e por solicitação (`requestLocks`), consulta de disponibilidade diária e mensal/por período, criação/listagem/remoção de bloqueios manuais, desistência formal com validação do prazo, confirmação automática idempotente (`confirmDueScheduledAppointments` + `confirmIfDeadlinePassed`) e expiração automática de pendentes (`expireOverduePendingRequests`).
  - `EmailOutboxService`: novos eventos incluídos na lista `EMAIL_ELIGIBLE_TYPES` para entrega assíncrona resiliente via Outbox.
- **Infraestrutura (`br.com.buscavet.infrastructure`)**:
  - `ServiceRequestEntity`, `VetScheduleBlockEntity`, `ScheduleOccurrenceEntity` e repositórios JPA (`JpaVetRepositories`, `JpaScheduleRepositories`).
  - `ScheduleConfirmationJob`: job persistente via Quarkus Scheduler (`@Scheduled(every = "30s")`) seguro para múltiplas instâncias e reinicializações do servidor.
- **Frontend (HTML5 + CSS3 + ES Modules nativo, sem bibliotecas pesadas externas)**:
  - `AppointmentCalendarHelpers.js`: utilitários puros para grades mensais/semanais, fuso `America/Sao_Paulo`, mapeamento de cores/estados e formatação regressiva da janela de desistência.
  - `VetCalendarView.js`: agenda inspirada no Google Calendar dentro da identidade visual do BuscaVet (`#1d7b62`, `#155c49`, `#f7f8f4`, modo claro/escuro, zero emojis), com visões **Mês / Semana / Dia**, navegação `< / Hoje / >`, legenda de estados, gestão de bloqueios manuais (no portal veterinário) e clique direto para `AppointmentDetailDrawerView`.
  - `VeterinarianProfileView.js`: duas ações explícitas em perfis do portal: **Atendimento imediato** e **Agendar consulta**.
  - `ServiceRequestWizardView.js`: calendário mensal interativo integrado à etapa de agendamento, atalho **Próximo horário disponível**, grade de horários de 45 min com status (`Disponível` / `Ocupado` / `Bloqueado`), aviso de margem de deslocamento em visitas domiciliares e revalidação automática em conflito `409 Conflict`.
  - `AppointmentDetailDrawerView.js`: exibição de `acceptedAt`, `declineDeadline` (com contagem regressiva), `confirmedAt`, `declinedAt`, `declineReason`, botão de desistência dentro do prazo (com formulário de justificativa obrigatória), bloqueio da desistência após `CONFIRMED` e suporte financeiro/chat/deslocamento mantido integralmente.

---

## 2. Estados dos Atendimentos e Máquina de Transições

```
PENDING ──► ACCEPTED      (atendimento imediato aceito)
        ──► SCHEDULED     (agendamento aceito -> inicia janela de desistência)
        ──► REJECTED      (recusa inicial; justificativa obrigatória em agendados; libera horário)
        ──► CANCELLED     (cancelado pelo tutor antes do aceite; libera horário)
        ──► EXPIRED       (expiração automática sem resposta; libera horário)

SCHEDULED ──► CONFIRMED   (confirmação definitiva automática quando now >= declineDeadline)
          ──► DECLINED    (desistência unilateral do vet antes de declineDeadline; libera horário)
          ──► IN_PROGRESS (início efetivo do atendimento)
          ──► CANCELLED   (cancelamento por tutor ou vet; registra ocorrência e libera horário)
          ──► NO_SHOW     (ausência registrada; registra ocorrência)

CONFIRMED ──► IN_PROGRESS (início efetivo do atendimento)
          ──► CANCELLED   (cancelamento excepcional após confirmação; registra ocorrência)
          ──► NO_SHOW     (ausência registrada; registra ocorrência)

IN_PROGRESS ──► COMPLETED (conclusão; bloqueada se houver acréscimo de valor pendente)
            ──► CANCELLED
            ──► NO_SHOW

Estados terminais: COMPLETED, DECLINED, REJECTED, CANCELLED, EXPIRED, NO_SHOW
```

**Observação de segurança:** A rota legada `PATCH /api/vet-portal/me/service-requests/{id}/status` rejeita explicitamente tentativas manuais de definir `CONFIRMED` (`409 Conflict`) e roteia `DECLINED` exclusivamente pelo serviço transacional `declineRequest`.

---

## 3. Regra do Prazo de Desistência e Confirmação Automática

Todas as constantes são centralizadas em `SchedulePolicyConfig` (`application.properties`):

| Antecedência da consulta (`scheduledAt - acceptedAt`) | Janela de desistência (`declineDeadline`) | Propriedade |
|---|---|---|
| Até 24 horas (`≤ 24h`) | **4 horas** após o aceite | `buscavet.schedule.decline-window-short-hours=4` |
| Entre 24 e 72 horas (`> 24h` e `≤ 72h`) | **8 horas** após o aceite | `buscavet.schedule.decline-window-medium-hours=8` |
| Acima de 72 horas (`> 72h`) | **12 horas** após o aceite | `buscavet.schedule.decline-window-long-hours=12` |

- O `declineDeadline` é sempre limitado a no máximo o instante `scheduledAt` (nunca ultrapassa o horário da consulta).
- **Garantia contra atraso do job e reinicialização:**
  1. O `declineDeadline` é persistido em banco (`vet_service_requests.decline_deadline`, indexado por `idx_vsr_status_decline_deadline`).
  2. O agendador persistente `ScheduleConfirmationJob` executa a cada 30s (`confirmDueScheduledAppointments` e `expireOverduePendingRequests`) com proteção por `synchronized(lockFor(requestId))` + `OptimisticLockException` (`@Version`), garantindo **idempotência** (sem duplicidade de eventos ou notificações).
  3. Toda operação de leitura ou mutação (`getRequestDetail`, `listTutorRequests`, `listVetRequests`, `declineRequest`, `startCare`, `cancelRequest`, `markNoShow`) invoca `reconcileAutomatedTransitions` / `confirmIfDeadlinePassed`. Assim, mesmo que o job esteja atrasado, uma tentativa tardia de desistência (`now >= declineDeadline`) promove o registro para `CONFIRMED` e retorna **`409 Conflict`**.

---

## 4. Endpoints REST Adicionados / Estendidos

| Método | Rota | Autenticação / Papel | Descrição |
|---|---|---|---|
| `GET` | `/api/service-requests/availability?vetProfileId=&date=&modality=` | Público | Retorna slots de 45 min do dia com `status` (`AVAILABLE`, `OCCUPIED`, `BLOCKED`, `PAST`) e margem de deslocamento em `HOME_VISIT`. |
| `GET` | `/api/service-requests/calendar/availability?vetProfileId=&from=&to=&modality=` | Público | Retorna disponibilidade agregada por dia (até 62 dias), margem de deslocamento da modalidade e o próximo horário livre (`nextAvailable`). |
| `PATCH` | `/api/service-requests/{id}/decline` | Autenticado (`VETERINARIAN`, dono do atendimento) | Registra desistência formal dentro da janela (`now < declineDeadline`) com justificativa obrigatória, libera o slot, cria `ScheduleOccurrence` e notifica tutor. |
| `GET` | `/api/service-requests/{id}/occurrences` | Autenticado (somente tutor ou vet participante) | Lista ocorrências estruturadas vinculadas ao atendimento. |
| `GET` | `/api/vet-portal/me/calendar?from=&to=` | Autenticado (`VETERINARIAN`) | Retorna agendamentos do período + bloqueios manuais + jornada semanal do veterinário autenticado. |
| `GET` | `/api/vet-portal/me/schedule-blocks?from=&to=` | Autenticado (`VETERINARIAN`) | Lista bloqueios manuais do veterinário autenticado. |
| `POST` | `/api/vet-portal/me/schedule-blocks` | Autenticado (`VETERINARIAN`) | Cria bloqueio manual (`startAt`, `endAt`, `reason`), validando conflitos com consultas já reservadas (`409`). |
| `DELETE` | `/api/vet-portal/me/schedule-blocks/{blockId}` | Autenticado (`VETERINARIAN`, dono do bloqueio) | Remove bloqueio manual e libera o período imediatamente. |
| `GET` | `/api/tutor/me/calendar?from=&to=` | Autenticado (`TUTOR`) | Retorna exclusivamente os atendimentos do tutor autenticado no período. |

---

## 5. Disponibilidade, Margem de Deslocamento e Concorrência

- **Fuso horário oficial:** `America/Sao_Paulo` (`buscavet.schedule.timezone=America/Sao_Paulo`).
- **Duração padrão de slot:** 45 minutos (compatível com duração variável entre 15 e 240 minutos).
- **Estados que reservam horário:** `PENDING` (não expirado), `ACCEPTED`, `SCHEDULED`, `CONFIRMED` e `IN_PROGRESS`, além de registros ativos em `vet_schedule_blocks`.
- **Margem de deslocamento domiciliar:** `buscavet.schedule.home-visit-travel-buffer-minutes=30`. Sempre que o agendamento existente ou o novo pedido for `HOME_VISIT`, exige-se 30 minutos livres antes e depois da consulta, impedindo sobreposições irrealistas de deslocamento.
- **Proteção contra condição de corrida:** Na criação (`POST /api/service-requests`) e no aceite (`PATCH /api/service-requests/{id}/accept`), um lock sincronizado por `vetProfileId` revalida em banco todos os agendamentos ativos e bloqueios manuais antes de persistir; caso outro tutor tenha reservado o mesmo horário simultaneamente, o servidor retorna **`409 Conflict`** e o wizard do tutor recarrega automaticamente a agenda atualizada.

---

## 6. Migrações de Banco de Dados e Compatibilidade

- **Migração forward:** `src/main/resources/db/migrations/V20261228_01__appointment_calendar_and_decline_window.sql`
  - Adiciona `accepted_at`, `decline_deadline`, `declined_at` e `decline_reason` em `vet_service_requests` com `ADD COLUMN IF NOT EXISTS`.
  - Preenche `accepted_at = COALESCE(confirmed_at, requested_at)` para registros históricos já aceitos/agendados.
  - Cria índice composto `idx_vsr_status_decline_deadline` em `(status, decline_deadline)`.
  - Cria tabelas `vet_schedule_blocks` e `schedule_occurrences` com índices de consulta por veterinário/período e solicitação/conta.
- **Migração rollback:** `src/main/resources/db/migrations/V20261228_01__appointment_calendar_and_decline_window.rollback.sql`
- **Compatibilidade com H2 e PostgreSQL:** Todas as novas colunas e entidades mapeiam tipos padrão JPA (`Instant`, `String`, `Long`), executando integralmente em H2 (suíte de testes) e prontas para PostgreSQL 14+ em produção.

---

## 7. Registro de Ocorrências (Base para Política Futura de Penalidades)

A tabela `schedule_occurrences` registra sem cobrança financeira automática:

- `VET_INITIAL_REJECT`: recusa inicial do veterinário sobre solicitação agendada.
- `VET_DECLINED_AFTER_ACCEPT`: desistência do veterinário após aceite, dentro do prazo.
- `TUTOR_CANCELLED_IN_WINDOW`: cancelamento pelo tutor enquanto o agendamento ainda estava em janela de desistência.
- `TUTOR_CANCELLED_CONFIRMED`: cancelamento pelo tutor após confirmação definitiva.
- `TUTOR_CANCELLED_NEAR_START`: cancelamento pelo tutor a menos de 6 horas do horário agendado.
- `VET_CANCELLED_CONFIRMED`: cancelamento excepcional pelo veterinário após confirmação definitiva.
- `TUTOR_NO_SHOW` / `VET_NO_SHOW`: ausência registrada.

---

## 8. Notificações e E-mails Transacionais (Outbox)

Todas as transições emitem notificações internas em `UserNotificationService` e enfileiram e-mails assíncronos em `EmailOutboxService`:

- Solicitação agendada enviada → `SCHEDULE_REQUESTED` (veterinário).
- Agendamento aceito → `REQUEST_SCHEDULED` (tutor, informando prazo de confirmação).
- Confirmação definitiva automática → `SCHEDULE_CONFIRMED` (tutor e veterinário).
- Desistência dentro do prazo → `SCHEDULE_DECLINED_BY_VET` (tutor, com justificativa).
- Expiração sem resposta → `SCHEDULE_EXPIRED` (tutor).
- Recusa / cancelamento → `REQUEST_REJECTED` / `REQUEST_CANCELLED` (parte impactada).

---

## 9. Testes Executados e Evidências

- **Backend (Quarkus + JUnit 5 + RestAssured + H2):**
  - `AppointmentCalendarAndDeclineTest` (5 cenários integrados): disponibilidade mensal/diária, bloqueios manuais, buffer de 30 min em atendimento domiciliar, cálculo de prazos de 4h/8h/12h, desistência com justificativa obrigatória e liberação de slot, confirmação automática via `ScheduleConfirmationJob` com idempotência, bloqueio de desistência tardia (`409`) mesmo com job atrasado, corrida concorrente entre dois tutores (`[201, 409]`), liberação de slots por recusa/cancelamento/expiração, registro de `ScheduleOccurrence`, enfileiramento no `EmailOutbox`, isolamento IDOR e bloqueio de bypass na rota legada.
  - Regressão completa da suíte existente (`66` testes anteriores + `5` novos = `71` testes passando).
- **Frontend (Node.js native test runner + `node --check`):**
  - `src/test/js/appointment-calendar.test.mjs`: grade mensal/semanal, parsing de datas, conversão `America/Sao_Paulo`, classificação de disponibilidade diária, contagem regressiva de desistência, paridade 100% entre `pt-BR.json`, `en.json` e `es.json`, ausência total de emojis e ausência de handlers inline.
  - `security-frontend.test.mjs`, `floating-chat-state.test.mjs` e `pricing-and-specialties.test.mjs`: todos verdes (`19/19` testes passando).

---

## 10. Limitações Conhecidas e Próximos Passos

1. **Validação em PostgreSQL real:** A suíte automatizada executa sobre H2 em memória; a migração `V20261228_01__appointment_calendar_and_decline_window.sql` foi revisada estaticamente para sintaxe PostgreSQL 14+ e deve ser aplicada no banco PostgreSQL antes do próximo deploy de produção (ou automaticamente via `hibernate.schema-management.strategy` quando configurado).
2. **Duração personalizada por especialidade:** O backend já aceita `durationMinutes` entre 15 e 240 minutos; atualmente a interface de agendamento utiliza o padrão de 45 minutos por consulta.
3. **Política de penalidades:** As ocorrências já estão estruturadas e auditadas em `schedule_occurrences`, sem cobranças financeiras automáticas, prontas para futura governança de reputação ou regras comerciais.
