package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.PasswordResetToken;

import java.time.Instant;
import java.util.Optional;

/**
 * Hexagonal repository port for one-time password reset tokens.
 */
public interface PasswordResetTokenRepository {

    PasswordResetToken save(PasswordResetToken token);

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    /**
     * Marks all active (unused, un-invalidated, non-expired) tokens for a user as invalidated.
     */
    int invalidateActiveTokensForUser(Long userId, Instant now);

    /**
     * Atomically consumes a single active token in one database update statement.
     * Returns 1 if and only if this caller won consumption; 0 if already used, invalidated, expired, or missing.
     */
    int consumeTokenAtomically(String tokenHash, Instant now);

    /**
     * Safely removes expired, used, or invalidated tokens strictly older than cutoff.
     * Never deletes currently active usable tokens.
     */
    long deleteExpiredOrConsumedBefore(Instant cutoff);
}
