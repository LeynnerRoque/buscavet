package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.repository.RateLimiter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.HealthCheck;
import org.eclipse.microprofile.health.HealthCheckResponse;
import org.eclipse.microprofile.health.Readiness;

/**
 * Health check de prontidão (Readiness) para o backend de Rate Limiting (/q/health/ready).
 * Quando o backend é Redis, executa PING e sinaliza DOWN em caso de indisponibilidade.
 */
@Readiness
@ApplicationScoped
public class RedisRateLimiterHealthCheck implements HealthCheck {
    private final RateLimiter rateLimiter;

    @Inject
    public RedisRateLimiterHealthCheck(RateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    public HealthCheckResponse call() {
        boolean healthy = rateLimiter.isHealthy();
        return HealthCheckResponse.named("buscavet-rate-limiter")
                .status(healthy)
                .withData("backend", rateLimiter.backendName())
                .build();
    }
}
