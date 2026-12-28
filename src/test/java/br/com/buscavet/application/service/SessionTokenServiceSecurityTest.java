package br.com.buscavet.application.service;

import br.com.buscavet.domain.repository.RevokedSessionRepository;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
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

    private static final SecureRandom RANDOM = new SecureRandom();

    private static String generateEphemeralTestKey() {
        byte[] bytes = new byte[36];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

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
        String shortSecret = "too-short-test-val";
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
        String validSecret = generateEphemeralTestKey();
        String otherSecret = generateEphemeralTestKey();
        RevokedSessionRepository sharedRepo = inMemoryRevokedRepo();
        SessionTokenService beforeRestart = new SessionTokenService(validSecret, 3600, sharedRepo, true);

        String token = beforeRestart.issueToken(42L, "vet@buscavet.test");
        assertEquals(Long.valueOf(42L), beforeRestart.verifyAndExtractAccountId(token));

        // Simulate restart: new service instance initialized with the same external secret
        SessionTokenService afterRestart = new SessionTokenService(validSecret, 3600, sharedRepo, true);
        assertEquals(Long.valueOf(42L), afterRestart.verifyAndExtractAccountId(token));

        // A different secret must reject the token
        SessionTokenService differentKey = new SessionTokenService(otherSecret, 3600, sharedRepo, true);
        assertNull(differentKey.verifyAndExtractAccountId(token));
    }
}
