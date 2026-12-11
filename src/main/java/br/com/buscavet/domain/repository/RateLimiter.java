package br.com.buscavet.domain.repository;

/**
 * Porta de domínio para controle de taxa (Rate Limiting).
 * Permite alternar entre armazenamento em memória (dev/test/instância única)
 * e armazenamento distribuído (Redis atômico via Lua ZSET) sem alterar filtros ou serviços.
 */
public interface RateLimiter {
    record Decision(boolean allowed, int remaining, long retryAfterSeconds, boolean backendUnavailable) {
        public Decision(boolean allowed, int remaining, long retryAfterSeconds) {
            this(allowed, remaining, retryAfterSeconds, false);
        }
    }

    Decision tryConsume(String key, int maxRequests, long windowSeconds);

    void resetAll();

    default boolean isHealthy() {
        return true;
    }

    default String backendName() {
        return "memory";
    }
}
