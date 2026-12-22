package br.com.buscavet.domain.repository;

import java.time.Instant;

/**
 * Domain repository port for server-side session revocation (survives restarts and multi-instance deployments).
 * Stores only session identifiers (UUID or SHA-256 hash), never raw session tokens.
 */
public interface RevokedSessionRepository {

    void revoke(String sessionId, Long accountId, Instant revokedAt, Instant expiresAt);

    boolean isRevoked(String sessionId);

    long deleteExpiredBefore(Instant cutoff);
}
