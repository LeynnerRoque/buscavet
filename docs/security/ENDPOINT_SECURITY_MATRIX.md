# Matriz Completa de Endpoints e Permissões — BuscaVet

> **Referência:** Branch `feat/vet-specialties-pricing-adjustments` (`29d72a1`)  
> **Total mapeado:** 49 endpoints distribuídos em 11 recursos REST (`src/main/java/br/com/buscavet/interfaces/rest/`)

## 1. Autenticação (`/api/auth` — `AuthResource.java`)

| Método | Rota | Requer Auth? | Papel Autorizado | Proprietário | Dados Retornados | Dados Modificados | Validações | Riscos Identificados |
|---|---|---|---|---|---|---|---|---|
| `POST` | `/api/auth/register` | Não | Público | Conta criada | `AuthResponse` (**inclui `token`**) + cookie `HttpOnly` | `vet_accounts`, `tutor_profiles` (se Tutor) | Nome, e-mail, senha ≥ 6, privacy (só Tutor) | `BV-AUD-008` (token no JSON), `BV-AUD-011` (senha ≥ 6, enumeração, sem rate limit, sem privacy p/ Vet) |
| `POST` | `/api/auth/login` | Não | Público | Conta autenticada | `AuthResponse` (**inclui `token`**) + cookie `HttpOnly` | Contadores rate limit | E-mail, senha BCrypt, papel solicitado | `BV-AUD-006` (bypass XFF + OOM), `BV-AUD-008` (token no JSON) |
| `POST` | `/api/auth/oidc/exchange` | Não | Público | Conta OIDC | `AuthResponse` (**inclui `token`**) + cookie `HttpOnly` | `vet_accounts`, perfis (foto/subject) | Assinatura JWKS, `iss`, `aud`, `exp`, `iat`, `email_verified` | `BV-AUD-012` (`state`/`nonce` opcionais, sem cache anti-replay), `BV-AUD-008` |
| `GET` | `/api/auth/oidc/google/start` | OIDC (`@Authenticated`) | Google OIDC | Usuário Google | Redirect 303 + cookie `BUSCAVET_SESSION` | `vet_accounts`, perfis | `email_verified`, conflito provedor/papel | Validar redirect/config HTTPS real em homologação |
| `GET` | `/api/auth/oidc/microsoft/start` | OIDC (`@Authenticated`) | Microsoft OIDC | Usuário Microsoft | Redirect 303 + cookie `BUSCAVET_SESSION` | `vet_accounts`, perfis | `email_verified`, conflito provedor/papel | Tenant desabilitado por padrão; validar em homologação |
| `POST` | `/api/auth/roles` | Sim | Qualquer autenticado | Própria conta | `AuthUserResponse` | `vet_accounts.roles`, cria `tutor_profiles` | Papel válido, privacy p/ Tutor | `BV-AUD-017` (auto-promoção para `VETERINARIAN` sem verificação de CRMV) |
| `GET` | `/api/auth/me` | Sim | Qualquer autenticado | Própria conta | `AuthUserResponse` | Nenhum | Sessão HMAC + não revogada | Controle adequado |
| `POST` | `/api/auth/logout` | Opcional | Própria sessão | Própria sessão | `200 OK` + cookies expirados | `revoked_sessions` | Revoga Cookie e/ou Bearer | Controle adequado (revogação persistida) |

---

## 2. Portal do Veterinário (`/api/vet-portal` — `VetAccountResource.java`)

| Método | Rota | Requer Auth? | Papel Autorizado | Proprietário | Dados Retornados | Dados Modificados | Validações | Riscos Identificados |
|---|---|---|---|---|---|---|---|---|
| `GET` | `/api/vet-portal/public/profiles` | Não | Público | Todos os vets | Lista completa `VetProfileResponse` (**inclui `email`, `telefone`**) | Nenhum | Filtro distância, especialidade, `homeService` | `BV-AUD-015` (sem paginação, scraping de e-mail/telefone) |
| `GET` | `/api/vet-portal/public/profiles/{id}` | Não | Público | Vet `{id}` | `VetProfileResponse` | Nenhum | Existência do perfil | `BV-AUD-015` (exposição pública direta de e-mail/telefone) |
| `GET` | `/api/vet-portal/public/profiles/{id}/reviews` | Não | Público | Vet `{id}` | `ReputationResponse` (oculta `FLAGGED` comment) | Nenhum | Existência do perfil | Controle adequado |
| `POST` | `/api/vet-portal/public/profiles/{id}/service-requests` | **NÃO (Legado)** | **Público** | Vet `{id}` | `ServiceRequestResponse` | `vet_service_requests` | Apenas `tutorName` e `petName` | **`BV-AUD-004` (ALTA — spam/injeção anônima sem auth nem rate limit)** |
| `GET` | `/api/vet-portal/me/profile` | Sim | `VETERINARIAN` | Própria conta | `VetProfileResponse` | Nenhum | Papel `VETERINARIAN` | Controle adequado |
| `PUT` | `/api/vet-portal/me/profile` | Sim | `VETERINARIAN` | Própria conta | `VetProfileResponse` | `vet_profiles`, `vet_accounts.photo_url` | Campos obrigatórios, especialidades livres, preços > 0, `PhotoUrlValidator` | `BV-AUD-007` (URL HTTPS externa arbitrária + falta de magic bytes/EXIF) |
| `DELETE` | `/api/vet-portal/me/profile` | Sim | `VETERINARIAN` | Própria conta | `204 No Content` | Deleta `vet_profiles` | Papel `VETERINARIAN` | `BV-AUD-018` (deixa conta e dados históricos órfãos) |
| `GET` | `/api/vet-portal/me/service-requests` | Sim (Legado) | `VETERINARIAN` | Próprio perfil | Lista `ServiceRequestResponse` | Nenhum | Papel `VETERINARIAN`, escopo por `vetProfileId` | Sem paginação (rota legada) |
| `PATCH` | `/api/vet-portal/me/service-requests/{requestId}/status` | Sim (Legado) | `VETERINARIAN` | Próprio perfil | `ServiceRequestResponse` | `vet_service_requests.status` | Apenas existência no perfil | **`BV-AUD-003` (ALTA — burla máquina de estados, acréscimos pendentes, `finalPrice` e auditoria)** |
| `GET` | `/api/vet-portal/me/requests` | Sim | `VETERINARIAN` | Próprio perfil | `PagedCareRequestsResponse` | Lazy expiration `PENDING -> EXPIRED` | Paginação (max 50), filtros, máscara endereço pré-aceite | Controle adequado |
| `GET` | `/api/vet-portal/me/requests/{requestId}` | Sim | `VETERINARIAN` | Participante | `CareRequestDetailResponse` | Lazy expiration | Valida participação (`403` terceiros) | Controle adequado |
| `GET` | `/api/vet-portal/me/reviews` | Sim | `VETERINARIAN` | Própria conta | `ReputationResponse` | Nenhum | Papel `VETERINARIAN` | Controle adequado |

---

## 3. Área do Tutor e Pets (`/api/tutor` — `TutorResource.java`)

| Método | Rota | Requer Auth? | Papel Autorizado | Proprietário | Dados Retornados | Dados Modificados | Validações | Riscos Identificados |
|---|---|---|---|---|---|---|---|---|
| `GET` | `/api/tutor/me` | Sim | `TUTOR` (no service) | Própria conta | `TutorProfileResponse` | Cria perfil default se ausente | `authService.requireRole(TUTOR)` | Controle adequado (recomendável reforçar no resource também) |
| `PUT` | `/api/tutor/me` | Sim | `TUTOR` | Própria conta | `TutorProfileResponse` | `tutor_profiles`, `vet_accounts` | Comprimentos, `PhotoUrlValidator` | `BV-AUD-007` (URL externa / sem magic bytes / EXIF) |
| `GET` | `/api/tutor/me/pets` | Sim | `TUTOR` | Própria conta | Lista `PetResponse` | Nenhum | Escopo `tutorAccountId` | Controle adequado |
| `POST` | `/api/tutor/me/pets` | Sim | `TUTOR` | Própria conta | `PetResponse` (`201`) | `pets` | Espécie/porte/sexo, data nascimento, foto | `BV-AUD-007` (foto); sem limite máximo de pets por conta |
| `GET` | `/api/tutor/me/pets/{id}` | Sim | `TUTOR` | Próprio pet | `PetResponse` | Nenhum | `findByIdAndTutorAccountId` (anti-IDOR) | Controle adequado |
| `PUT` | `/api/tutor/me/pets/{id}` | Sim | `TUTOR` | Próprio pet | `PetResponse` | `pets` | `findByIdAndTutorAccountId` (anti-IDOR) | `BV-AUD-007` (foto) |
| `DELETE` | `/api/tutor/me/pets/{id}` | Sim | `TUTOR` | Próprio pet | `204 No Content` | Deleta `pets` | `deleteByIdAndTutorAccountId` (anti-IDOR) | Controle adequado |
| `GET` | `/api/tutor/me/requests` | Sim | `TUTOR` | Própria conta | `PagedCareRequestsResponse` | Lazy expiration | Papel `TUTOR`, paginação (max 50) | Controle adequado |
| `GET` | `/api/tutor/me/requests/{id}` | Sim | `TUTOR` | Participante | `CareRequestDetailResponse` | Lazy expiration | Papel `TUTOR` + participação (`403` terceiros) | Controle adequado |
| `GET` | `/api/tutor/me/reviews` | Sim | `TUTOR` | Própria conta | `ReputationResponse` | Nenhum | Papel `TUTOR` | Controle adequado |

---

## 4. Atendimentos, Deslocamento, Chat, Acréscimos e Avaliações (`/api/service-requests` — `ServiceRequestResource.java`)

| Método | Rota | Requer Auth? | Papel Autorizado | Proprietário | Dados Retornados | Dados Modificados | Validações | Riscos Identificados |
|---|---|---|---|---|---|---|---|---|
| `GET` | `/api/service-requests/availability` | Não | Público | Vet `vetProfileId` | `AvailabilityResponse` (slots livres/ocupados) | Nenhum | Data YYYY-MM-DD, horários do vet | Baixo (expõe ocupação de horários, sem dados de tutores) |
| `POST` | `/api/service-requests` | Sim | `TUTOR` | Tutor criador | `CareRequestDetailResponse` (`201`) | `vet_service_requests`, `events`, `notifications`, `email_outbox` | Posse do pet, especialidade, modalidade, preço configurado, anti-autochamado, conflito agenda | Sem rate limit de criação de chamados |
| `GET` | `/api/service-requests/{id}` | Sim | Participante | Tutor ou Vet | `CareRequestDetailResponse` | Lazy expiration | Participante estrito (`403`), máscara endereço pré-aceite | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/accept` | Sim | `VETERINARIAN` | Vet do chamado | `CareRequestDetailResponse` | `vet_service_requests`, `travel`, `events`, `notifications` | Transição válida, lock + `@Version`, conflito agenda, preserva `originalPrice` | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/reject` | Sim | `VETERINARIAN` | Vet do chamado | `CareRequestDetailResponse` | `vet_service_requests`, `events`, `notifications` | Transição válida, lock + `@Version` | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/cancel` | Sim | Participante | Tutor ou Vet | `CareRequestDetailResponse` | `vet_service_requests`, encerra `travel`, `events`, `notifications` | Tutor bloqueado em `IN_PROGRESS`, lock + `@Version` | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/start` | Sim | `VETERINARIAN` | Vet do chamado | `CareRequestDetailResponse` | `vet_service_requests`, `events`, `notifications` | Transição válida, lock + `@Version` | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/complete` | Sim | `VETERINARIAN` | Vet do chamado | `CareRequestDetailResponse` | `vet_service_requests.finalPrice`, encerra `travel`, `events`, `notifications` | Bloqueia se acréscimo `PENDING` (`409`), calcula `finalPrice` no backend | Pode ser contornado pela rota legada (`BV-AUD-003`) |
| `PATCH` | `/api/service-requests/{id}/no-show` | Sim | `VETERINARIAN` | Vet do chamado | `CareRequestDetailResponse` | `vet_service_requests`, encerra `travel`, `events`, `notifications` | Transição válida, lock + `@Version` | Controle adequado |
| `GET` | `/api/service-requests/{id}/messages` | Sim | Participante | Tutor ou Vet | `ChatMessagesPageResponse` | Nenhum | Participante (`403`), aceite confirmado (`400`), limite max 100 | Controle adequado |
| `POST` | `/api/service-requests/{id}/messages` | Sim | Participante | Tutor ou Vet | `ChatMessageResponse` (`201`) | `service_chat_messages`, `notifications` (sem corpo) | Chat ativo (`400`), rate limit 25/min, max 1000 chars | Rate limit em memória (não distribuído multi-instância) |
| `PATCH` | `/api/service-requests/{id}/messages/read` | Sim | Participante | Tutor ou Vet | `{markedRead}` | `service_chat_messages`, `user_notifications` | Participante (`403`), aceite confirmado | Controle adequado |
| `GET` | `/api/service-requests/{id}/travel` | Sim | Participante | Tutor ou Vet | `TravelSessionResponse` | Nenhum | Participante (`403`), coordenadas ocultas após término | Controle adequado |
| `POST` | `/api/service-requests/{id}/travel/start` | Sim | `VETERINARIAN` | Vet (`HOME_VISIT`) | `TravelSessionResponse` | `service_travel_sessions`, `notifications` | Modalidade domiciliar, estado ativo, coords válidas | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/travel/location` | Sim | `VETERINARIAN` | Vet (`HOME_VISIT`) | `TravelSessionResponse` | `service_travel_sessions` | Estado `EN_ROUTE`, range lat/lng | `BV-AUD-018` (sem rate limit ou sanidade de salto GPS) |
| `PATCH` | `/api/service-requests/{id}/travel/eta` | Sim | `VETERINARIAN` | Vet (`HOME_VISIT`) | `TravelSessionResponse` | `service_travel_sessions`, `notifications` | Range 1–360 min | `BV-AUD-018` (sem rate limit dedicado) |
| `PATCH` | `/api/service-requests/{id}/travel/arrived` | Sim | `VETERINARIAN` | Vet (`HOME_VISIT`) | `TravelSessionResponse` | Encerra compartilhamento e limpa `currentLat/Lng` | Vet autorizado | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/travel/stop` | Sim | `VETERINARIAN` | Vet (`HOME_VISIT`) | `TravelSessionResponse` | Encerra compartilhamento e limpa `currentLat/Lng` | Vet autorizado | Controle adequado |
| `GET` | `/api/service-requests/{id}/price-adjustments` | Sim | Participante | Tutor ou Vet | `PriceAdjustmentsResponse` | Nenhum | Participante estrito (`403`) | Controle adequado |
| `POST` | `/api/service-requests/{id}/price-adjustments` | Sim | `VETERINARIAN` | Vet do chamado | `PriceAdjustmentResponse` (`201`) | `service_request_price_adjustments`, `events`, `notifications` | Estado aberto (`409`), valor > 0, descrição/justificativa obrigatórias | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/price-adjustments/{adjustmentId}/approve` | Sim | `TUTOR` | Tutor do chamado | `PriceAdjustmentResponse` | `price_adjustments`, sincroniza `estimatedValue`, `events`, `notifications` | Tutor estrito (`403`), estado aberto, ajuste `PENDING`, lock + `@Version` | Controle adequado |
| `PATCH` | `/api/service-requests/{id}/price-adjustments/{adjustmentId}/reject` | Sim | `TUTOR` | Tutor do chamado | `PriceAdjustmentResponse` | `price_adjustments`, `events`, `notifications` | Tutor estrito (`403`), estado aberto, ajuste `PENDING`, lock + `@Version` | Controle adequado |
| `POST` | `/api/service-requests/{id}/reviews` | Sim | Participante | Tutor ou Vet | `ReviewResponse` (`201`) | `service_reviews` | Estado `COMPLETED`, nota 1–5, anti-duplicidade (`409`), moderação anti-PII | Controle adequado |

---

## 5. Notificações, Mídia, Estabelecimentos, Geocoding, Legado e Saúde

| Método | Rota | Requer Auth? | Papel Autorizado | Proprietário | Dados Retornados | Dados Modificados | Validações | Riscos Identificados |
|---|---|---|---|---|---|---|---|---|
| `GET` | `/api/notifications` | Sim | Qualquer autenticado | Própria conta | `NotificationsPageResponse` | Nenhum | Paginação (max 50), escopo `recipientAccountId` | Controle adequado |
| `PATCH` | `/api/notifications/{id}/read` | Sim | Qualquer autenticado | Própria notificação | `NotificationResponse` | `user_notifications` | `findByIdAndRecipient` (anti-IDOR) | Controle adequado |
| `PATCH` | `/api/notifications/read-all` | Sim | Qualquer autenticado | Própria conta | `{markedRead}` | `user_notifications` | Escopo `recipientAccountId` | Controle adequado |
| `GET` | `/api/media/avatar/vet/{vetProfileId}` | Não | Público | Vet `{vetProfileId}` | Binário imagem ou **Redirect 307** | Nenhum | MIME allowlist, `nosniff`, ETag | **`BV-AUD-007` (ALTA — Open Redirect 307 para URL HTTPS externa arbitrária)** |
| `GET` | `/api/media/avatar/tutor/{tutorAccountId}` | Sim | Próprio ou Vet com chamado | Tutor `{tutorAccountId}` | Binário imagem ou Redirect 307 | Nenhum | Sessão + vínculo de chamado | `BV-AUD-015` (acesso mantido mesmo após recusa/expiração), `BV-AUD-007` |
| `GET` | `/api/media/avatar/pet/{petId}` | Sim | Próprio ou Vet com chamado | Tutor do pet | Binário imagem ou Redirect 307 | Nenhum | Sessão + vínculo de chamado | `BV-AUD-015` (acesso mantido mesmo após recusa/expiração), `BV-AUD-007` |
| `GET` | `/api/establishments/nearby` | Não | Público | Base pública CSV | Lista estabelecimentos (max 300) | Nenhum | `lat/lng` obrigatórios, `radiusKm ≤ 100` | Controle adequado |
| `GET` | `/api/establishments/bounds` | Não | Público | Base pública CSV | Lista estabelecimentos | Nenhum | Bounding box válida | Controle adequado |
| `GET` | `/api/establishments/status` | Não | Público | Base pública CSV | Estatísticas do dataset | Nenhum | Nenhuma | Baixo (expõe caminho interno/contagem de carga) |
| `POST` | `/api/establishments/reload` | **NÃO** | **Público** | Operação admin | `DatasetStatus` | Recarrega CSV completo em RAM | **Nenhuma** | **`BV-AUD-005` (ALTA — DoS de CPU/RAM sem autenticação)** |
| `GET` | `/api/establishments/{id}` | Não | Público | Base pública CSV | Detalhe do estabelecimento | Nenhum | Existência | Controle adequado |
| `GET` | `/api/geocoding/search` | Não | Público | Proxy Nominatim | `GeocodingResponse` | Nenhum | URLEncoder, timeout 5s, `countrycodes=br` | Sem rate limiting por IP (risco de bloqueio da cota do Nominatim) |
| `GET` | `/api/specialties` | Não | Público | Catálogo legado | Lista `SpecialtyResponse` | Nenhum | Nenhuma | Controle adequado |
| `GET` | `/api/health/nearby` | Não | Público | Saúde app | `"Health check successful"` | Nenhum | Nenhuma | Controle adequado |
| `GET` | `/api/veterinarians` | Não | Público (Legado) | Tabela `veterinarians` | Lista `VetResponse` | Nenhum | `lat/lng` juntos, `radiusKm > 0` | Sem paginação |
| `GET` | `/api/veterinarians/{id}` | Não | Público (Legado) | Tabela `veterinarians` | `VetResponse` | Nenhum | Existência | Controle adequado |
| `POST` | `/api/veterinarians` | **NÃO (Legado)** | **Público** | Tabela `veterinarians` | `VetResponse` (`201`) | Insere `veterinarians` | Apenas formato dos campos | **`BV-AUD-002` (CRÍTICA — criação não autenticada)** |
| `PUT` | `/api/veterinarians/{id}` | **NÃO (Legado)** | **Público** | Tabela `veterinarians` | `VetResponse` | Sobrescreve `veterinarians` | Apenas formato dos campos | **`BV-AUD-002` (CRÍTICA — alteração não autenticada)** |
| `DELETE` | `/api/veterinarians/{id}` | **NÃO (Legado)** | **Público** | Tabela `veterinarians` | `204 No Content` | Exclui `veterinarians` | Existência | **`BV-AUD-002` (CRÍTICA — exclusão não autenticada)** |
