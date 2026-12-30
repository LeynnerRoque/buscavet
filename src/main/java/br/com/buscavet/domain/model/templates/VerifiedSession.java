package br.com.buscavet.domain.model.templates;

import java.time.Instant;

/**
 * Verified internal BuscaVet session extracted from an HMAC-SHA256 signed token.
 */
public record VerifiedSession(
        Long accountId,
        String email,
        String sessionId,
        Instant expiresAt,
        long credentialsVersion
) {
    public VerifiedSession(Long accountId, String email, String sessionId, Instant expiresAt) {
        this(accountId, email, sessionId, expiresAt, 1L);
    }
}
