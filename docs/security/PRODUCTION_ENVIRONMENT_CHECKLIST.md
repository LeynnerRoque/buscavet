# Checklist Operacional de Ambiente de Produção — BuscaVet

**NÃO realize deploy ou atualização da branch `prod` antes de validar integralmente todos os itens abaixo.**

---

## 1. Variáveis de Ambiente Obrigatórias (Secret Manager)

- [ ] `BUSCAVET_JWT_SECRET`: segredo criptográfico aleatório com **>= 32 bytes** (256+ bits, ex.: `openssl rand -base64 48`). Nunca reutilizar segredos de dev/test.
- [ ] `BUSCAVET_JWT_PREVIOUS_SECRET`: vazio na implantação inicial; preencher apenas durante janelas planejadas de rotação de chave.
- [ ] `BUSCAVET_ADMIN_API_TOKEN`: segredo administrativo exclusivo de alta entropia (`>= 32 bytes`) para `POST /api/establishments/reload`.
- [ ] `BUSCAVET_CORS_ORIGINS`: lista explícita de origens HTTPS oficiais (ex.: `https://buscavet.com.br,https://www.buscavet.com.br`). **Nunca `*`.**
- [ ] `BUSCAVET_COOKIE_SECURE=true` e `BUSCAVET_FORCE_HTTPS=true`.
- [ ] `BUSCAVET_DB_URL`, `BUSCAVET_DB_USER`, `BUSCAVET_DB_PASSWORD`: banco PostgreSQL gerenciado com TLS (`sslmode=require`).
- [ ] `BUSCAVET_SCHEMA_STRATEGY=validate` (padrão de produção após Flyway).

## 2. Rate Limiting Distribuído (Redis)

- [ ] `BUSCAVET_RATELIMIT_BACKEND=redis` (obrigatório para > 1 réplica; sem fallback silencioso).
- [ ] `BUSCAVET_REDIS_URL=rediss://...` (Redis 7+ gerenciado com TLS e senha forte em rede privada).
- [ ] `BUSCAVET_RATELIMIT_FAIL_CLOSED_BUCKETS=auth,admin-reload`.
- [ ] Monitoramento ativo no endpoint `GET /q/health/ready` (`buscavet-rate-limiter == UP`) e alertas para `RATELIMIT_REDIS_UNAVAILABLE`.

## 3. OAuth 2.0 / OIDC (Google e Microsoft)

- [ ] `BUSCAVET_OIDC_ENABLED=true` (somente se login social estiver habilitado no ambiente).
- [ ] `BUSCAVET_GOOGLE_CLIENT_ID` e `BUSCAVET_GOOGLE_CLIENT_SECRET` configurados no Secret Manager + redirect URI `https://<dominio>/api/auth/oidc/google/callback` cadastrada no Google Cloud Console.
- [ ] `BUSCAVET_MICROSOFT_CLIENT_ID` e `BUSCAVET_MICROSOFT_CLIENT_SECRET` configurados no Secret Manager + redirect URI `https://<dominio>/api/auth/oidc/microsoft/callback` cadastrada no Microsoft Entra ID.
- [ ] `BUSCAVET_OIDC_LOG_LEVEL=INFO` (nunca `DEBUG` permanente em produção).
- [ ] Fluxos E2E Google e Microsoft validados em homologação HTTPS (ver [`OIDC_CONFIGURATION.md`](./OIDC_CONFIGURATION.md)).

## 4. Banco de Dados PostgreSQL e Flyway

- [ ] Backup lógico (`pg_dump`) completo realizado antes da primeira execução do Flyway `V2`.
- [ ] Script somente leitura [`scripts/db/pre_migration_integrity_check.sql`](../../scripts/db/pre_migration_integrity_check.sql) executado com **0 registros órfãos / duplicidades** (ou saneamento manual aprovado e auditado concluído).
- [ ] Migrações `V1` e `V2` validadas em PostgreSQL 16 real (CI Testcontainers e/ou banco de homologação).
- [ ] Usuário PostgreSQL de runtime sem privilégios DDL após a migração aplicada.

## 5. Container, Supply Chain e CI/CD

- [ ] `Dockerfile` utilizando exclusivamente digests SHA-256 verificados (`maven:3.9.9-eclipse-temurin-21@sha256:...` e `eclipse-temurin:21-jre@sha256:...`), executando como `USER 185`.
- [ ] Pipeline `.github/workflows/ci.yml` executado e aprovado em **todos os jobs** (`build-and-test` com PostgreSQL/Redis Testcontainers, `secret-scan-gitleaks`, `sast-semgrep`, `sca-trivy`, `sca-dependency-check`).
- [ ] Scan DAST passivo/baseline (`dast-zap-staging`) executado contra homologação HTTPS sem achados Críticos/Altos abertos.
- [ ] Base nacional `data/national/buscavet_estabelecimentos.csv` (48.276 estabelecimentos) íntegra e verificada.

## 6. Go / No-Go Final

- [ ] Todos os itens críticos e altos revisados e sem bloqueadores abertos.
- [ ] Aprovação formal do responsável antes de propagar para `prod` e acionar deploy.
