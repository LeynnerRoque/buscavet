package br.com.buscavet.domain.model.templates;

/**
 * Outcome of a login rate limit evaluation.
 */
public record RateLimitDecision(
        boolean allowed,
        int remainingAttempts,
        long retryAfterSeconds
) {
    public static RateLimitDecision allow(int remainingAttempts) {
        return new RateLimitDecision(true, Math.max(0, remainingAttempts), 0L);
    }

    public static RateLimitDecision block(long retryAfterSeconds) {
        return new RateLimitDecision(false, 0, Math.max(1L, retryAfterSeconds));
    }
}
