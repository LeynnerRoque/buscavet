package br.com.buscavet.application.service;

import br.com.buscavet.domain.repository.RevokedSessionRepository;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit security tests for BV-AUD-001 (JWT/HMAC secret fail-fast validation & restart continuity).
 */
class SessionTokenServiceSecurityTest {

    private static final String VALID_PROD_SECRET = "9fK2mP7xQ4vR8wZ1cN6bT3hY5jL0dS2uA8eW4qG7pM1kX9nC";

    private static RevokedSessionRepository inMemoryRevokedRepo() {
        Set<String> revoked = ConcurrentHashMap.newKeySet();
        return new RevokedSessionRepository() {
            @Override
            public void revoke(String sessionId, Long accountId, Instant revokedAt, Instant expiresAt) {
                revoked.add(sessionId);
            }

            @Override
            public boolean isRevoked(String sessionId) {
                return revoked.contains(sessionId);
            }

            @Override
            public long deleteExpiredBefore(Instant cutoff) {
                return 0;
            }
        };
    }

    @Test
    void rejectsNullOrBlankSecretInProduction() {
        IllegalStateException exNull = assertThrows(
                IllegalStateException.class,
                () -> new SessionTokenService(null, 3600, inMemoryRevokedRepo(), true));
        assertTrue(exNull.getMessage().contains("BUSCAVET_JWT_SECRET"));

        IllegalStateException exBlank = assertThrows(
                IllegalStateException.class,
                () -> new SessionTokenService("   ", 3600, inMemoryRevokedRepo(), true));
        assertTrue(exBlank.getMessage().contains("BUSCAVET_JWT_SECRET"));
    }

    @Test
    void rejectsShortOrLowEntropySecretWithoutLeakingSecretValue() {
        String shortSecret = "ShortSecret_12345";
        IllegalStateException exShort = assertThrows(
                IllegalStateException.class,
                () -> new SessionTokenService(shortSecret, 3600, inMemoryRevokedRepo(), true));
        assertFalse(exShort.getMessage().contains(shortSecret), "Erro nunca pode expor o segredo");

        String lowEntropy = "a".repeat(48);
        IllegalStateException exEntropy = assertThrows(
                IllegalStateException.class,
                () -> new SessionTokenService(lowEntropy, 3600, inMemoryRevokedRepo(), true));
        assertFalse(exEntropy.getMessage().contains(lowEntropy), "Erro nunca pode expor o segredo");
    }

    @Test
    void rejectsKnownPlaceholderSecretsInProductionWithoutLeakingValue() {
        String[] placeholders = {
                "buscavet-dev-secret-change-in-production-2026",
                "local-dev-only-buscavet-hmac-key-do-not-use-in-prod-2026",
                "test-only-buscavet-ephemeral-hmac-key-at-least-48-bytes-long",
                "changeme-placeholder-secret-value-for-application-2026"
        };
        for (String placeholder : placeholders) {
            IllegalStateException ex = assertThrows(
                    IllegalStateException.class,
                    () -> new SessionTokenService(placeholder, 3600, inMemoryRevokedRepo(), true),
                    "Placeholder deve ser rejeitado em produção: " + placeholder);
            assertFalse(ex.getMessage().contains(placeholder), "Mensagem de erro não pode imprimir o segredo");
        }
    }

    @Test
    void issuesAndValidatesTokensAcrossSimulatedRestartWithSameSecret() {
        RevokedSessionRepository sharedRepo = inMemoryRevokedRepo();
        SessionTokenService beforeRestart = new SessionTokenService(VALID_PROD_SECRET, 3600, sharedRepo, true);

        String token = beforeRestart.issueToken(42L, "vet@buscavet.test");
        assertEquals(Long.valueOf(42L), beforeRestart.verifyAndExtractAccountId(token));

        // Simulate restart: new service instance initialized with the same external secret
        SessionTokenService afterRestart = new SessionTokenService(VALID_PROD_SECRET, 3600, sharedRepo, true);
        assertEquals(Long.valueOf(42L), afterRestart.verifyAndExtractAccountId(token));

        // A different secret must reject the token
        SessionTokenService differentKey = new SessionTokenService(
                "Z7qL3mN8vK2pR5wX9cT4hB6yF1dJ0sU8eA3gM7nP2kW5xQ9v", 3600, sharedRepo, true);
        assertNull(differentKey.verifyAndExtractAccountId(token));
    }
}
