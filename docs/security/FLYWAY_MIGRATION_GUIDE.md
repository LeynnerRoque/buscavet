# Guia de Migrações Flyway e Integridade Referencial PostgreSQL — BuscaVet

Este guia documenta a adoção do **Flyway** (`quarkus-flyway` + `flyway-database-postgresql`) e das restrições de integridade referencial no PostgreSQL (`BV-SEC-021`), com garantia de **migração não-destrutiva** em bancos já existentes.

---

## 1. Estrutura das Migrações Versionadas

Localização: `src/main/resources/db/migration/`

| Versão | Arquivo | Finalidade | Destrutiva? |
| :---: | :--- | :--- | :---: |
| **V1** | `V1__initial_schema.sql` | Criação idempotente (`CREATE TABLE IF NOT EXISTS`) das 8 tabelas da aplicação (`specialties`, `vet_accounts`, `vets`, `vet_specialties`, `veterinary_establishments`, `vet_profiles`, `vet_service_requests`, `revoked_session_tokens`) com suporte a `${json_type}` (`jsonb` no PostgreSQL, `json` no H2). | **Não** |
| **V2** | `V2__add_referential_integrity_and_indexes.sql` | Garante coluna `vets.owner_account_id`, cria índices de segurança/consulta e adiciona as 5 Foreign Keys explícitas. | **Não** (nunca apaga registros) |

> **Base Nacional CSV:** `data/national/buscavet_estabelecimentos.csv` (48.276 estabelecimentos) permanece intacta e independente das migrações transacionais.

---

## 2. Regras de Chaves Estrangeiras e Justificativas de Domínio

| Constraint | Tabela Filha → Pai | `ON DELETE` | `ON UPDATE` | Justificativa de Domínio |
| :--- | :--- | :---: | :---: | :--- |
| `fk_vet_profiles_account` | `vet_profiles.account_id → vet_accounts.id` | **`CASCADE`** | `NO ACTION` | Um perfil profissional pertence exclusivamente a uma conta autenticada; remover a conta deve remover o perfil vinculado. |
| `fk_vet_service_requests_profile` | `vet_service_requests.vet_profile_id → vet_profiles.id` | **`CASCADE`** | `NO ACTION` | Alinhado à exclusão transacional em `VetAccountManagementService#deleteMyProfile`, impedindo solicitações órfãs no banco. |
| `fk_vets_owner_account` | `vets.owner_account_id → vet_accounts.id` | **`SET NULL`** | `NO ACTION` | Preserva registros públicos/legados do diretório `vets` mesmo que uma conta seja removida (`owner_account_id` já aceita `NULL` para seeds). |
| `fk_vet_specialties_vet` | `vet_specialties.vet_id → vets.id` | **`CASCADE`** | `NO ACTION` | Remove associações da tabela de junção N:N ao excluir o veterinário. |
| `fk_vet_specialties_specialty` | `vet_specialties.specialty_id → specialties.id` | **`RESTRICT`** | `NO ACTION` | Impede remoção acidental de uma especialidade ainda referenciada por profissionais cadastrados. |

---

## 3. Procedimento Obrigatório em Bancos PostgreSQL Pré-Existentes

**Nunca aplique V2 em um banco populado sem executar o diagnóstico prévio:**

1. **Backup completo (obrigatório):**
   ```bash
   pg_dump --format=custom --file=buscavet_pre_flyway_$(date +%Y%m%d_%H%M).dump "$BUSCAVET_DB_URL"
   ```
2. **Auditoria somente leitura de órfãos e duplicidades:**
   Execute [`scripts/db/pre_migration_integrity_check.sql`](../../scripts/db/pre_migration_integrity_check.sql):
   ```bash
   psql "$BUSCAVET_DB_URL" -f scripts/db/pre_migration_integrity_check.sql
   ```
3. **Saneamento manual (somente se alguma contagem for > 0):**
   - Exporte os registros órfãos afetados para tabela/CSV de auditoria antes de qualquer correção manual.
   - Nunca execute deleção automática em lote sem aprovação do responsável pelos dados.
   - Para `vets.owner_account_id` órfãos, atualize para `NULL` (`UPDATE vets SET owner_account_id = NULL WHERE ...`).
4. **Execução controlada da migração:**
   - A aplicação inicia com `quarkus.flyway.baseline-on-migrate=true` e `quarkus.flyway.baseline-version=1`, registrando `V1` como linha de base sem recriar tabelas e aplicando apenas `V2`.
   - Com `quarkus.hibernate-orm.schema-management.strategy=validate`, o Hibernate valida estritamente todas as entidades contra o schema migrado sem alterar DDL em runtime.
5. **Privilégios mínimos em produção (recomendação operacional):**
   - Utilize credencial com privilégio DDL apenas durante a janela/job de migração; em runtime normal da aplicação, use usuário PostgreSQL restrito a `SELECT, INSERT, UPDATE, DELETE` (`BUSCAVET_FLYWAY_MIGRATE=false` após a migração aplicada).

---

## 4. Rollback Documentado de V2 (Sem Perda de Dados)

Caso seja necessário reverter exclusivamente as constraints de `V2` sem afetar dados existentes:

```sql
ALTER TABLE vet_specialties DROP CONSTRAINT IF EXISTS fk_vet_specialties_specialty;
ALTER TABLE vet_specialties DROP CONSTRAINT IF EXISTS fk_vet_specialties_vet;
ALTER TABLE vets DROP CONSTRAINT IF EXISTS fk_vets_owner_account;
ALTER TABLE vet_service_requests DROP CONSTRAINT IF EXISTS fk_vet_service_requests_profile;
ALTER TABLE vet_profiles DROP CONSTRAINT IF EXISTS fk_vet_profiles_account;
```

E, para restauração completa do estado anterior, utilize `pg_restore` a partir do backup tirado no Passo 1.

---

## 5. Status de Validação

- **Validado localmente (`FlywayMigrationAndIntegrityTest`):** inicialização de banco vazio, Hibernate `validate`, violação de FK em órfãos, `ON DELETE CASCADE`, `ON DELETE SET NULL`, migração não-destrutiva de banco pré-populado via `baselineOnMigrate=true` e idempotência em reinicialização (executado em H2 `MODE=PostgreSQL`).
- **Validação em PostgreSQL 16 real:** teste automatizado pronto em `FlywayMigrationAndIntegrityTest#validatesMigrationsAndConstraintsAgainstRealPostgreSql16Container` (`PostgreSQLContainer("postgres:16-alpine")`), executado automaticamente no GitHub Actions CI (`ubuntu-latest` com Docker ativo); não executado localmente por ausência de Docker daemon em execução nesta máquina Windows.
