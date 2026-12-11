package br.com.buscavet.domain.repository;

/**
 * Porta de domínio para controle de taxa (Rate Limiting).
 * Permite substituir a implementação em memória por armazenamento distribuído (ex.: Redis)
 * sem alterar filtros ou serviços de aplicação.
 */
public interface RateLimiter {
    record Decision(boolean allowed, int remaining, long retryAfterSeconds) {}

    Decision tryConsume(String key, int maxRequests, long windowSeconds);

    void resetAll();
}
