# Guia do Pipeline DevSecOps e Scanners de Segurança no CI — BuscaVet

Este guia documenta a arquitetura de segurança contínua configurada em [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) (`BV-SEC-022` e `BV-SEC-024`).

---

## 1. Jobs Configurados no Pipeline

| Job | Ferramenta | Escopo | Política de Bloqueio | Artefatos |
| :--- | :--- | :--- | :--- | :--- |
| `build-and-test` | Maven/Quarkus + Testcontainers + Pytest + Node.js 22 | Compilação, testes unitários/integração/segurança (incluindo PostgreSQL 16 + Redis 7 reais via Docker), calibração geográfica e verificação JS ESM/i18n/SRI/CSP | Bloqueia em qualquer falha de teste ou erro de frontend | Logs CI |
| `secret-scan-gitleaks` | **Gitleaks** (`gitleaks-action@v2`) | Todo o histórico Git (`fetch-depth: 0`) contra chaves, tokens, senhas e credenciais | **Bloqueia em qualquer segredo detectado** | Relatório Gitleaks |
| `sast-semgrep` | **Semgrep** (`p/owasp-top-ten`, `p/java`, `p/javascript`, `p/python`) | Código Java, JS, Python, `Dockerfile` e workflows | **Bloqueia em achados severidade `ERROR`** | `semgrep-results.sarif` |
| `sca-trivy` | **Trivy** (`trivy-action@0.28.0`) | Filesystem (`vuln,misconfig,secret`) + imagem Docker construída localmente (sem push) | **Bloqueia em `CRITICAL` e `HIGH`** (com fix disponível) | `trivy-fs.sarif`, `trivy-image.sarif` |
| `sca-dependency-check` | **OWASP Dependency-Check** | Dependências Maven (`pom.xml` e transitivas) contra NVD | **Bloqueia em CVSS `>= 7.0`** | `reports/` (HTML/JSON/SARIF) |
| `dast-zap-staging` | **OWASP ZAP Baseline** | Somente disparo manual (`workflow_dispatch`) contra `staging_url` HTTPS autorizada | Bloqueia em alertas falhos; guardrail impede execução contra domínio de produção | Relatório ZAP |

---

## 2. Política de Falha do Pipeline e Tratamento de Falsos Positivos

1. **Bloqueio obrigatório (sem bypass):**
   - Qualquer segredo real exposto no código ou histórico Git;
   - Vulnerabilidades `CRITICAL` ou `HIGH` com correção disponível no Trivy;
   - Achados `ERROR` no Semgrep;
   - CVEs `CVSS >= 7.0` confirmados no OWASP Dependency-Check;
   - Falhas na suíte automatizada de testes de segurança/regressão.
2. **Governança de falsos positivos e aceitação temporária de risco:**
   - **Proibido** criar supressões genéricas (`*`, diretórios inteiros ou desabilitar regras amplas).
   - Para OWASP Dependency-Check, utilize exclusivamente [`docs/security/owasp-dependency-check-suppressions.xml`](./owasp-dependency-check-suppressions.xml) com:
     - CVE específico;
     - Evidência técnica objetiva de não-explorabilidade no BuscaVet;
     - Responsável pela aprovação;
     - Data de expiração `until="YYYY-MM-DD"` (máximo de **90 dias**).
   - Para Trivy, qualquer exceção em `.trivyignore` deve incluir comentário com CVE, justificativa e data limite de revisão.
3. **Proteção de segredos no CI:**
   - Opcionalmente configure `secrets.NVD_API_KEY` no GitHub Repository Secrets para acelerar o OWASP Dependency-Check (sem nunca imprimir valores em stdout).
   - Nenhum job realiza `docker push` ou deploy em produção automaticamente.

---

## 3. Execução Local dos Scanners (Quando Instalados)

```powershell
# Frontend (executável localmente com Node.js 22)
node scripts/ci/check_frontend.mjs

# Exemplos caso os binários locais sejam instalados na estação:
# gitleaks detect --source . --verbose
# semgrep scan --config p/owasp-top-ten --config p/java --config p/javascript --config p/python src scripts Dockerfile
# trivy fs --severity CRITICAL,HIGH --ignore-unfixed .
```

> **Nota de Transparência:** Os binários externos `gitleaks`, `semgrep`, `trivy` e `owasp-zap` não estão instalados localmente nesta máquina Windows; os primeiros resultados reais desses scanners serão produzidos na primeira execução do workflow no GitHub Actions após autorização de push da branch.
