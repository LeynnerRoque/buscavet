package br.com.buscavet.domain.port;

import br.com.buscavet.domain.model.templates.RateLimitDecision;

/**
 * Hexagonal domain port for login brute-force protection.
 * Allows plugging an in-memory adapter (single instance) or a distributed adapter (Redis/DB) for multi-instance deployments.
 */
public interface LoginRateLimiter {

    RateLimitDecision checkAllowed(String normalizedEmail, String clientOrigin);

    RateLimitDecision recordFailure(String normalizedEmail, String clientOrigin);

    void recordSuccess(String normalizedEmail, String clientOrigin);

    void reset();
}
