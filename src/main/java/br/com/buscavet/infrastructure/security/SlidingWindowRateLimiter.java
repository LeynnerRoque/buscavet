package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.repository.RateLimiter;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Implementação em memória com janela deslizante (sliding window) e limite de entradas.
 * Adequada para instância única e testes; em implantações multi-instância, recomenda-se
 * substituir por adaptador distribuído (ex.: Redis) implementando a porta {@link RateLimiter}.
 */
@ApplicationScoped
public class SlidingWindowRateLimiter implements RateLimiter {
    private static final int MAX_BUCKETS = 10_000;
    private final Map<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    @Override
    public Decision tryConsume(String key, int maxRequests, long windowSeconds) {
        if (maxRequests <= 0 || windowSeconds <= 0) {
            return new Decision(true, Integer.MAX_VALUE, 0L);
        }
        long nowMs = Instant.now().toEpochMilli();
        long windowMs = windowSeconds * 1000L;

        if (buckets.size() > MAX_BUCKETS) {
            evictStale(nowMs, windowMs);
        }

        Deque<Long> timestamps = buckets.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (timestamps) {
            long cutoff = nowMs - windowMs;
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequests) {
                long oldest = timestamps.peekFirst() != null ? timestamps.peekFirst() : nowMs;
                long retryMs = Math.max(1000L, (oldest + windowMs) - nowMs);
                long retrySec = (retryMs + 999L) / 1000L;
                return new Decision(false, 0, retrySec);
            }
            timestamps.addLast(nowMs);
            int remaining = Math.max(0, maxRequests - timestamps.size());
            return new Decision(true, remaining, 0L);
        }
    }

    @Override
    public void resetAll() {
        buckets.clear();
    }

    private void evictStale(long nowMs, long windowMs) {
        long cutoff = nowMs - windowMs;
        buckets.entrySet().removeIf(entry -> {
            Deque<Long> q = entry.getValue();
            synchronized (q) {
                while (!q.isEmpty() && q.peekFirst() <= cutoff) {
                    q.pollFirst();
                }
                return q.isEmpty();
            }
        });
    }
}
