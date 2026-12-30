package br.com.buscavet.domain.model.templates;

import java.time.Instant;

/**
 * One-time password reset token record.
 * Stores exclusively the SHA-256 hash of the raw CSPRNG token, never the raw secret.
 */
public record PasswordResetToken(
        Long id,
        Long userId,
        String tokenHash,
        Instant createdAt,
        Instant expiresAt,
        Instant usedAt,
        Instant invalidatedAt,
        String requestIp
) {
    public boolean isActiveAt(Instant instant) {
        return usedAt == null
                && invalidatedAt == null
                && expiresAt != null
                && instant != null
                && instant.isBefore(expiresAt);
    }
}
