# Guia de Configuração OAuth 2.0 / OpenID Connect (Google e Microsoft) — BuscaVet

Este guia documenta a configuração oficial do Quarkus 4 OIDC (`quarkus-oidc`) no BuscaVet para autenticação federada segura via **Google** e **Microsoft Entra ID / Contas Pessoais**, sem expor qualquer credencial real.

---

## 1. Arquitetura do Fluxo OIDC no BuscaVet

1. O usuário inicia login social em `GET /api/auth/oidc/{google|microsoft}/start`.
2. O backend redireciona para `/api/auth/oidc/{provider}/callback`, protegido por `@Tenant("{provider}")` e `@Authenticated`.
3. O **Quarkus OIDC** executa automaticamente:
   - Geração e validação criptográfica do cookie criptografado de `state` (proteção CSRF OAuth);
   - **PKCE (`pkce-required=true`)** com desafio `S256`;
   - **Validação de `nonce` (`nonce-required=true`)** contra replay de `id_token`;
   - Validação criptográfica da assinatura JWKS, `iss`, `aud`, `exp` e `nbf`;
   - Consulta ao endpoint `UserInfo` (`user-info-required=true`).
4. [`AuthResource#handleOidcUser`](../../src/main/java/br/com/buscavet/interfaces/rest/AuthResource.java) e [`AuthService#loginWithVerifiedOidc`](../../src/main/java/br/com/buscavet/application/service/AuthService.java) exigem:
   - `email`, `sub` e **`email_verified == true`**;
   - **Bloqueio de vínculo automático entre provedores** (se já existir conta local `EMAIL` ou de outro provedor com o mesmo e-mail, o acesso é negado com `/?authError=account_provider_conflict`, prevenindo *pre-account takeover*).
5. Somente após validação completa é emitido o cookie de sessão `BUSCAVET_SESSION` (`HttpOnly`, `Secure`, `SameSite=Lax`, `Max-Age`) + `BUSCAVET_CSRF`.
6. No `POST /api/auth/logout`, o `jti` do JWT local é revogado na tabela `revoked_session_tokens` e `OidcSession#logout()` é invocado quando aplicável.

---

## 2. URLs de Callback a Cadastrar nos Provedores

Substitua `<DOMINIO_HTTPS>` pelo domínio oficial HTTPS de homologação ou produção (ex.: `https://homolog.buscavet.com.br` ou `https://buscavet.com.br`):

| Provedor | Authorized Redirect URI |
| :--- | :--- |
| **Google Cloud Console** | `https://<DOMINIO_HTTPS>/api/auth/oidc/google/callback` |
| **Microsoft Entra ID** | `https://<DOMINIO_HTTPS>/api/auth/oidc/microsoft/callback` |

> **Importante:** Nunca cadastre URLs `http://` em produção. Em desenvolvimento local (`%dev`), utilize apenas `http://localhost:8080/api/auth/oidc/{provider}/callback` em aplicativos OAuth dedicados de desenvolvimento.

---

## 3. Variáveis de Ambiente (Sem Segredos Reais)

Configure via Secret Manager ou painel seguro de variáveis do provedor de hospedagem (ex.: Render / Kubernetes Secrets):

```dotenv
# Ativa o módulo OIDC globalmente
BUSCAVET_OIDC_ENABLED=true
BUSCAVET_FORCE_HTTPS=true

# Google (Google Cloud Console -> Credentials -> OAuth 2.0 Client IDs)
BUSCAVET_OIDC_GOOGLE_ENABLED=true
BUSCAVET_GOOGLE_CLIENT_ID=<definir-no-secret-manager>
BUSCAVET_GOOGLE_CLIENT_SECRET=<definir-no-secret-manager>

# Microsoft (Entra ID -> App Registrations)
BUSCAVET_OIDC_MICROSOFT_ENABLED=true
BUSCAVET_MICROSOFT_AUTHORITY=https://login.microsoftonline.com/common/v2.0
BUSCAVET_MICROSOFT_CLIENT_ID=<definir-no-secret-manager>
BUSCAVET_MICROSOFT_CLIENT_SECRET=<definir-no-secret-manager>

# Nível de log OIDC seguro em produção (NUNCA usar DEBUG permanentemente)
BUSCAVET_OIDC_LOG_LEVEL=INFO
```

---

## 4. Checklist de Validação E2E em Homologação HTTPS

Antes de liberar OIDC em produção, execute esta bateria em ambiente de homologação HTTPS com credenciais reais:

- [ ] Clicar em **"Continuar com Google"** → confirmar redirecionamento para `https://accounts.google.com` com `code_challenge_method=S256`, `state` e `nonce`.
- [ ] Concluir login Google → confirmar redirecionamento para `/vet-home.html` com cookies `BUSCAVET_SESSION` (`HttpOnly`, `Secure`, `SameSite=Lax`, `Max-Age`) e `BUSCAVET_CSRF`.
- [ ] Repetir o fluxo completo com **"Continuar com Microsoft"** (`login.microsoftonline.com`).
- [ ] Testar conta local pré-existente (`EMAIL`) tentando login Google com mesmo e-mail → confirmar bloqueio (`/?authError=account_provider_conflict`).
- [ ] Testar replay da URL de callback capturada (`?code=...&state=...`) → confirmar rejeição sem emissão de sessão.
- [ ] Executar **Sair** na Vet Home → confirmar revogação do `jti` (`GET /api/auth/me` com cookie anterior retorna `401`).
- [ ] Inspecionar logs do servidor → confirmar ausência de `access_token`, `id_token`, `client_secret` e `DEBUG` OIDC.

> **Status Atual:** A lógica de validação de callbacks inválidos, `email_verified`, anti-conflito de provedor, rotação JWT e revogação foi validada automaticamente em `OidcAndSessionSecurityTest`. A execução E2E contra `accounts.google.com` e `login.microsoftonline.com` permanece **PENDENTE de credenciais e domínio HTTPS de homologação**.
