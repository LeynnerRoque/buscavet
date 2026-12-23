package br.com.buscavet.domain.model.templates;

import java.time.Instant;

/**
 * Verified internal BuscaVet session extracted from an HMAC-SHA256 signed token.
 */
public record VerifiedSession(
        Long accountId,
        String email,
        String sessionId,
        Instant expiresAt
) {}
