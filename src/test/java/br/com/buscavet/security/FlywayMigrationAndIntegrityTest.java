package br.com.buscavet.security;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes de migrações Flyway versionadas e integridade referencial (BV-SEC-021):
 * - Confirma execução V1 + V2 com Hibernate schema-management.strategy=validate;
 * - Confirma FKs reais (rejeição de órfãos, ON DELETE CASCADE e ON DELETE SET NULL);
 * - Confirma migração não-destrutiva de banco pré-populado (baseline-on-migrate=true) e reinicialização idempotente;
 * - Executa validação contra PostgreSQL 16 real via Testcontainers quando Docker estiver ativo (ex.: CI).
 */
@QuarkusTest
class FlywayMigrationAndIntegrityTest {

    @Inject
    DataSource dataSource;

    static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Test
    void verifiesFlywayHistoryAndReferentialIntegrityConstraints() throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            // 1. Confirma histórico Flyway V1 e V2 aplicados com sucesso
            int appliedCount = 0;
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT version, success FROM flyway_schema_history WHERE version IS NOT NULL ORDER BY installed_rank")) {
                while (rs.next()) {
                    assertTrue(rs.getBoolean("success"), "Migração Flyway deve estar marcada com success=true");
                    appliedCount++;
                }
            }
            assertTrue(appliedCount >= 2, "Pelo menos V1 e V2 devem estar aplicadas");

            // 2. FK rejeita vet_profiles com account_id inexistente
            assertThrows(SQLException.class, () -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO vet_profiles (account_id, nome, crmv, email, cidade, accepts_insurance, home_service, open_24_hours, latitude, longitude, updated_at) "
                                + "VALUES (99999999, 'Órfão', 'CRMV-ORPHAN', 'o@b.test', 'Campinas', false, false, false, -22.9, -47.0, CURRENT_TIMESTAMP)")) {
                    ps.executeUpdate();
                }
            });

            // 3. FK rejeita vet_service_requests com vet_profile_id inexistente
            assertThrows(SQLException.class, () -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO vet_service_requests (vet_profile_id, tutor_name, pet_name, pet_species, service_type, status, requested_at) "
                                + "VALUES (99999999, 'Tutor', 'Rex', 'Cão', 'Consulta', 'PENDENTE', CURRENT_TIMESTAMP)")) {
                    ps.executeUpdate();
                }
            });

            // 4. ON DELETE CASCADE (vet_accounts -> vet_profiles -> vet_service_requests) e ON DELETE SET NULL (vets.owner_account_id)
            String suffix = UUID.randomUUID().toString().substring(0, 8);
            long accountId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO vet_accounts (email, full_name, provider, created_at) VALUES (?, 'FK Test', 'EMAIL', CURRENT_TIMESTAMP)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, "fk-test-" + suffix + "@buscavet.test");
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    assertTrue(keys.next());
                    accountId = keys.getLong(1);
                }
            }

            long profileId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO vet_profiles (account_id, nome, crmv, email, cidade, accepts_insurance, home_service, open_24_hours, latitude, longitude, updated_at) "
                            + "VALUES (?, 'Dra FK', ?, ?, 'Campinas', false, false, true, -22.9, -47.0, CURRENT_TIMESTAMP)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setLong(1, accountId);
                ps.setString(2, "CRMV-FK-" + suffix);
                ps.setString(3, "fk-test-" + suffix + "@buscavet.test");
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    assertTrue(keys.next());
                    profileId = keys.getLong(1);
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO vet_service_requests (vet_profile_id, tutor_name, pet_name, pet_species, service_type, status, requested_at) "
                            + "VALUES (?, 'Tutor FK', 'Bob', 'Cão', 'Vacina', 'PENDENTE', CURRENT_TIMESTAMP)")) {
                ps.setLong(1, profileId);
                ps.executeUpdate();
            }

            long vetId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO vets (crmv, nome, email, cidade, latitude, longitude, owner_account_id) "
                            + "VALUES (?, 'Vet FK', ?, 'Campinas', -22.9, -47.0, ?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, "CRMV-VETFK-" + suffix);
                ps.setString(2, "vet-fk-" + suffix + "@buscavet.test");
                ps.setLong(3, accountId);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    assertTrue(keys.next());
                    vetId = keys.getLong(1);
                }
            }

            // Excluir conta deve disparar CASCADE em vet_profiles + vet_service_requests e SET NULL em vets.owner_account_id
            try (PreparedStatement ps = conn.prepareStatement("DELETE FROM vet_accounts WHERE id = ?")) {
                ps.setLong(1, accountId);
                assertEquals(1, ps.executeUpdate());
            }

            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM vet_profiles WHERE id = ?")) {
                ps.setLong(1, profileId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1), "ON DELETE CASCADE deve remover vet_profiles");
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM vet_service_requests WHERE vet_profile_id = ?")) {
                ps.setLong(1, profileId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertEquals(0, rs.getInt(1), "ON DELETE CASCADE deve remover vet_service_requests");
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT owner_account_id FROM vets WHERE id = ?")) {
                ps.setLong(1, vetId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertTrue(rs.next());
                    assertNull(rs.getObject(1), "ON DELETE SET NULL deve preservar registro em vets com owner_account_id=NULL");
                }
            }
        }
    }

    @Test
    void migratesPrePopulatedDatabaseNonDestructivelyAndIsIdempotentOnRestart() throws Exception {
        String jdbcUrl = "jdbc:h2:mem:buscavet_flyway_populated_" + UUID.randomUUID().toString().substring(0, 8)
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        // 1. Simula banco pré-existente (antes do Flyway) já populado com dados legítimos
        Flyway bootstrapV1 = Flyway.configure()
                .dataSource(jdbcUrl, "sa", "")
                .locations("classpath:db/migration")
                .placeholders(Map.of("json_type", "json"))
                .target("1")
                .load();
        bootstrapV1.migrate();

        try (Connection conn = java.sql.DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement st = conn.createStatement()) {
            // Remove tabela de histórico Flyway para simular banco legado criado por Hibernate update
            st.execute("DROP TABLE flyway_schema_history");
            st.execute("INSERT INTO vet_accounts (id, email, full_name, provider, created_at) VALUES (10, 'legacy@buscavet.test', 'Legado', 'EMAIL', CURRENT_TIMESTAMP)");
            st.execute("INSERT INTO vet_profiles (id, account_id, nome, crmv, email, cidade, accepts_insurance, home_service, open_24_hours, latitude, longitude, updated_at) "
                    + "VALUES (20, 10, 'Dra. Legado', 'CRMV-LEG-1', 'legacy@buscavet.test', 'Campinas', false, false, true, -22.9, -47.0, CURRENT_TIMESTAMP)");
        }

        // 2. Executa Flyway com baseline-on-migrate=true + baselineVersion=1 (migra V2 sem perder dados!)
        Flyway prodFlyway = Flyway.configure()
                .dataSource(jdbcUrl, "sa", "")
                .locations("classpath:db/migration")
                .placeholders(Map.of("json_type", "json"))
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load();
        var firstRun = prodFlyway.migrate();
        assertEquals(1, firstRun.migrationsExecuted, "Apenas V2 deve ser aplicada após baseline em V1");

        // 3. Simula reinicialização da aplicação: zero migrações pendentes, dados preservados intactos
        var restartRun = prodFlyway.migrate();
        assertEquals(0, restartRun.migrationsExecuted, "Reinicialização deve ser 100% idempotente");

        try (Connection conn = java.sql.DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM vet_profiles WHERE id = 20 AND account_id = 10")) {
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1), "Dados pré-existentes devem permanecer intactos após migração Flyway");
        }
    }

    @Test
    void migratesLegacyPreHardeningDatabaseMissingRevokedTokensTableAndOwnerAccountColumn() throws Exception {
        String jdbcUrl = "jdbc:h2:mem:buscavet_flyway_legacy_" + UUID.randomUUID().toString().substring(0, 8)
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

        // 1. Simula banco legado pré-hardening (como prod 4ff6fe3): SEM revoked_session_tokens e SEM vets.owner_account_id
        Flyway bootstrapV1 = Flyway.configure()
                .dataSource(jdbcUrl, "sa", "")
                .locations("classpath:db/migration")
                .placeholders(Map.of("json_type", "json"))
                .target("1")
                .load();
        bootstrapV1.migrate();

        try (Connection conn = java.sql.DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement st = conn.createStatement()) {
            st.execute("DROP TABLE flyway_schema_history");
            st.execute("DROP TABLE revoked_session_tokens");
            st.execute("ALTER TABLE vets DROP COLUMN owner_account_id");
            st.execute("INSERT INTO vet_accounts (id, email, full_name, provider, created_at) VALUES (10, 'legacy-prod@buscavet.test', 'Legado Prod', 'EMAIL', CURRENT_TIMESTAMP)");
            st.execute("INSERT INTO vet_profiles (id, account_id, nome, crmv, email, cidade, accepts_insurance, home_service, open_24_hours, latitude, longitude, updated_at) "
                    + "VALUES (20, 10, 'Dra. Legado Prod', 'CRMV-LEG-2', 'legacy-prod@buscavet.test', 'Campinas', false, false, true, -22.9, -47.0, CURRENT_TIMESTAMP)");
        }

        // 2. Executa repair() + migrate() com baseline-on-migrate=true e baselineVersion=1 (exatamente como em produção)
        Flyway prodFlyway = Flyway.configure()
                .dataSource(jdbcUrl, "sa", "")
                .locations("classpath:db/migration")
                .placeholders(Map.of("json_type", "json"))
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load();
        prodFlyway.repair();
        var result = prodFlyway.migrate();
        assertEquals(1, result.migrationsExecuted, "V2 deve criar revoked_session_tokens, owner_account_id, índices e FKs mesmo quando V1 foi pulada pelo baseline");

        // 3. Confirma que revoked_session_tokens foi criada e aceita revogações, e que os dados legados permanecem intactos
        try (Connection conn = java.sql.DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement st = conn.createStatement()) {
            st.execute("INSERT INTO revoked_session_tokens (jti, expires_at, revoked_at) VALUES ('jti-legacy-check', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM revoked_session_tokens WHERE jti = 'jti-legacy-check'")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
            try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM vet_profiles WHERE id = 20 AND account_id = 10")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @Test
    @EnabledIf("isDockerAvailable")
    void validatesMigrationsAndConstraintsAgainstRealPostgreSql16Container() throws Exception {
        try (PostgreSQLContainer pg = new PostgreSQLContainer("postgres:16-alpine")) {
            pg.start();
            Flyway flyway = Flyway.configure()
                    .dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("json_type", "jsonb"))
                    .baselineOnMigrate(true)
                    .baselineVersion("1")
                    .load();

            var result = flyway.migrate();
            assertEquals(2, result.migrationsExecuted);
            assertEquals(0, flyway.migrate().migrationsExecuted);

            try (Connection conn = java.sql.DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())) {
                assertThrows(SQLException.class, () -> {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "INSERT INTO vet_profiles (account_id, nome, crmv, email, cidade, accepts_insurance, home_service, open_24_hours, latitude, longitude, updated_at) "
                                    + "VALUES (88888, 'Órfão PG', 'CRMV-PG-0', 'o@pg.test', 'SP', false, false, false, -23.5, -46.6, NOW())")) {
                        ps.executeUpdate();
                    }
                });
            }

            // Também valida upgrade real de schema legado pré-hardening (sem revoked_session_tokens e sem vets.owner_account_id) no PostgreSQL 16
            try (Connection conn = java.sql.DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                 Statement st = conn.createStatement()) {
                st.execute("CREATE SCHEMA legacy_prod");
            }
            Flyway legacyBootstrap = Flyway.configure()
                    .dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                    .schemas("legacy_prod")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("json_type", "jsonb"))
                    .target("1")
                    .load();
            legacyBootstrap.migrate();

            try (Connection conn = java.sql.DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                 Statement st = conn.createStatement()) {
                st.execute("DROP TABLE legacy_prod.flyway_schema_history");
                st.execute("DROP TABLE legacy_prod.revoked_session_tokens");
                st.execute("ALTER TABLE legacy_prod.vets DROP COLUMN owner_account_id");
            }

            Flyway legacyUpgrade = Flyway.configure()
                    .dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                    .schemas("legacy_prod")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("json_type", "jsonb"))
                    .baselineOnMigrate(true)
                    .baselineVersion("1")
                    .load();
            legacyUpgrade.repair();
            assertEquals(1, legacyUpgrade.migrate().migrationsExecuted);
            assertEquals(0, legacyUpgrade.migrate().migrationsExecuted);
        }
    }
}
