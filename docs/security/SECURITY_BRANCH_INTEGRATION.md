# Histórico e Matriz de Integração de Branches — Hardening de Segurança BuscaVet

- **Data:** 2026-12-11
- **Repositório:** `https://github.com/LeynnerRoque/buscavet.git`
- **Estratégia:** Integração progressiva com merges explícitos (`--no-ff`) e revalidação completa da suíte (Java/Quarkus + Python + Frontend) em **cada** branch antes de avançar para a próxima.
- **Política de Segurança Git:** Zero `git reset --hard`, zero `git push --force`, zero descartes de commits exclusivos, zero deploy automático.

---

## 1. Análise Pré-Integração das Branches

| Branch | Commit Inicial | Relação com `4ff6fe3` | Commits Exclusivos | Observação |
| :--- | :--- | :--- | :--- | :--- |
| `origin/dev` | `4ff6fe3` | Ancestral comum (`Merge branch 'fix/buscavet-003.2-merged' into dev`) | Nenhum vs `main` | Idêntica a `origin/prod` |
| `origin/prod` | `4ff6fe3` | Ancestral comum | Nenhum vs `main` | Idêntica a `origin/dev` |
| `origin/main` | `6bedb25` | 2 commits à frente de `4ff6fe3` | `c27d972`, `6bedb25` (ambos apenas em `application.properties`) | Diretivas de proxy HTTPS preservadas; logs `DEBUG` OIDC e chaves legadas corrigidas |
| `fix/security-hardening` | `21ce02b` → `f4dec1b` | 6 commits à frente de `6bedb25` | Commits de hardening, testes e documentação | Ancestralidade linear limpa sobre `main` (`6bedb25`) e `dev`/`prod` (`4ff6fe3`) |

---

## 2. Sequência de Commits na Branch de Origem (`fix/security-hardening`)

| Ordem | Hash | Mensagem | Escopo |
| :---: | :--- | :--- | :--- |
| 1 | `c35f82d` | `fix(security): harden authentication, JWT sessions, OIDC, authorization and validation` | Backend Auth, JWT RFC 7519, revogação `jti`, OIDC Q4, RBAC/propriedade, validação, `application.properties` |
| 2 | `a899491` | `fix(security): add HTTP security headers, CSRF protection, rate limiting and XSS/SRI hardening` | Filtros CSP/HSTS/CSRF/RateLimit, cache Nominatim, URL sanitizer, frontend XSS/SRI/cookie-auth |
| 3 | `9e8a4ba` | `fix(security): harden geo-calibration exports, Dockerfile, dependencies and CI` | `audit_exporter.py`, `calibration_engine.py`, `Dockerfile`, `.dockerignore`, `pom.xml`, `ci.yml` |
| 4 | `d578089` | `test(security): add automated security hardening and regression test suites` | `VeterinarianResourceTest`, `SecurityHardeningTest`, `AdminReloadAndRateLimitSecurityTest`, `test_geo_calibration.py` |
| 5 | `21ce02b` | `docs(security): update audit artifacts and add remediation changelog and validation report` | Documentação de auditoria, changelog e validação |
| 6 | `f4dec1b` | `fix(security): send CSRF/cookies in VeterinarianApiService, expose sanitizeHttpUrl and expand E2E tests` | Correções da revisão pré-integração (`VeterinarianApiService.js`, `clean verify`, teste E2E completo) |

---

## 3. Registro dos Merges e Validação Pós-Merge

| Etapa | Fluxo | Hash do Merge (Código) | Conflitos | Java/Quarkus (`clean verify`) | Python (`pytest`) | Frontend (ESM/i18n/SRI) | Estado |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: | :---: |
| **A** | `fix/security-hardening` | `f4dec1b` *(base)* | — | **35/35** (`0` falhas) | **15/15** | **22 JS / 3 JSON / 2 HTML** (`0` erros) | **Validada** |
| **B** | `fix/security-hardening` → `dev` | `01e009c` | **0** | **35/35** (`0` falhas) | **15/15** | **22 JS / 3 JSON / 2 HTML** (`0` erros) | **Integrada e Validada** |
| **C** | `dev` → `main` | `83d516c` | **0** | **35/35** (`0` falhas) | **15/15** | **22 JS / 3 JSON / 2 HTML** (`0` erros) | **Integrada e Validada** |
| **D** | `main` → `prod` | `8cfbeef` | **0** | **35/35** (`0` falhas) | **15/15** | **22 JS / 3 JSON / 2 HTML** (`0` erros) | **Integrada e Validada (sem deploy)** |

*Nota:* Um commit final exclusivamente de documentação (`docs/security/*`) será propagado em seguida na mesma ordem (`fix/security-hardening` → `dev` → `main` → `prod`), mantendo a árvore de código-fonte idêntica nas 4 branches (`git diff` de código = vazio).

---

## 4. Estado Remoto e Comandos Prontos Pós-Autorização

Por segurança operacional (evitando disparo automático de deploys no Render/CI antes da revisão final e do provisionamento das variáveis de ambiente de produção), **nenhuma branch foi enviada com `git push` nesta etapa**.

Após revisar este relatório e confirmar que `BUSCAVET_JWT_SECRET`, `BUSCAVET_ADMIN_API_TOKEN` e `BUSCAVET_CORS_ORIGINS` estão configuradas nos ambientes correspondentes, os comandos autorizáveis são:

```powershell
# 1. Publicar branch de segurança e dev (homologação)
git push -u origin fix/security-hardening
git push origin dev

# 2. Somente após aprovação para main
git push origin main

# 3. Somente após aprovação explícita de janela de deploy em produção
git push origin prod
```
