package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.repository.RateLimiter;
import io.quarkus.redis.datasource.RedisDataSource;
import io.vertx.redis.client.Command;
import io.vertx.redis.client.Response;
import org.jboss.logging.Logger;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Set;
import java.util.UUID;

/**
 * Adaptador distribuído de Rate Limiting baseado em Redis com script Lua atômico (ZSET sliding window).
 *
 * Garantias de segurança e operação (BV-SEC-010):
 * - Execução atômica server-side (EVAL) eliminando condições de corrida entre múltiplas réplicas;
 * - TTL explícito (PEXPIRE) em toda chave para limitar consumo de memória;
 * - Chaves anonimizadas por SHA-256 (buscavet:rl:{bucket}:{hash}) — sem IPs, tokens ou PII em texto puro;
 * - Política explícita de indisponibilidade:
 *   - Rotas sensíveis (ex.: auth, admin-reload): FAIL-CLOSED (bloqueia com backendUnavailable=true -> HTTP 503);
 *   - Rotas públicas auxiliares (ex.: geocoding): FAIL-OPEN com alerta estruturado para manter disponibilidade;
 * - Sem fallback silencioso para memória local em produção.
 */
public class RedisSlidingWindowRateLimiter implements RateLimiter {
    private static final Logger LOG = Logger.getLogger(RedisSlidingWindowRateLimiter.class);
    private static final String KEY_PREFIX = "buscavet:rl:";
    private static final long FAIL_CLOSED_RETRY_SECONDS = 5L;

    /**
     * Script Lua atômico de janela deslizante por ZSET.
     * KEYS[1] = chave anonimizada
     * ARGV[1] = nowMs, ARGV[2] = windowMs, ARGV[3] = maxRequests, ARGV[4] = uniqueMember
     * Retorno: { allowed (0|1), remaining, retryAfterSeconds }
     */
    public static final String SLIDING_WINDOW_LUA = """
            local key = KEYS[1]
            local now_ms = tonumber(ARGV[1])
            local window_ms = tonumber(ARGV[2])
            local max_req = tonumber(ARGV[3])
            local member = ARGV[4]
            local cutoff = now_ms - window_ms
            redis.call('ZREMRANGEBYSCORE', key, '-inf', cutoff)
            local current = redis.call('ZCARD', key)
            if current >= max_req then
              local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
              local retry_ms = window_ms
              if oldest and oldest[2] then
                local candidate = (tonumber(oldest[2]) + window_ms) - now_ms
                if candidate > 1000 then
                  retry_ms = candidate
                else
                  retry_ms = 1000
                end
              end
              local retry_sec = math.floor((retry_ms + 999) / 1000)
              return {0, 0, retry_sec}
            end
            redis.call('ZADD', key, now_ms, member)
            redis.call('PEXPIRE', key, window_ms)
            local remaining = max_req - current - 1
            if remaining < 0 then remaining = 0 end
            return {1, remaining, 0}
            """;

    public interface RedisScriptExecutor {
        long[] evalSlidingWindow(String redisKey, long nowMs, long windowMs, int maxRequests, String member);

        boolean ping();

        void clearNamespace(String keyPrefix);
    }

    private final RedisScriptExecutor executor;
    private final Set<String> failClosedBuckets;

    public RedisSlidingWindowRateLimiter(RedisDataSource dataSource, Set<String> failClosedBuckets) {
        this(new QuarkusRedisScriptExecutor(dataSource), failClosedBuckets);
    }

    public RedisSlidingWindowRateLimiter(RedisScriptExecutor executor, Set<String> failClosedBuckets) {
        this.executor = executor;
        this.failClosedBuckets = failClosedBuckets == null ? Set.of("auth", "admin-reload") : Set.copyOf(failClosedBuckets);
    }

    @Override
    public Decision tryConsume(String key, int maxRequests, long windowSeconds) {
        if (maxRequests <= 0 || windowSeconds <= 0) {
            return new Decision(true, Integer.MAX_VALUE, 0L);
        }
        String bucket = extractBucket(key);
        String redisKey = buildHashedKey(bucket, key);
        long nowMs = Instant.now().toEpochMilli();
        long windowMs = windowSeconds * 1000L;
        String uniqueMember = nowMs + ":" + UUID.randomUUID();

        try {
            long[] result = executor.evalSlidingWindow(redisKey, nowMs, windowMs, maxRequests, uniqueMember);
            boolean allowed = result[0] == 1L;
            int remaining = (int) Math.max(0L, result[1]);
            long retryAfter = Math.max(0L, result[2]);
            return new Decision(allowed, remaining, retryAfter, false);
        } catch (RuntimeException ex) {
            boolean failClosed = failClosedBuckets.contains(bucket);
            LOG.errorf("RATELIMIT_REDIS_UNAVAILABLE bucket=%s policy=%s error=%s",
                    bucket, failClosed ? "FAIL_CLOSED" : "FAIL_OPEN", ex.getClass().getSimpleName());
            if (failClosed) {
                return new Decision(false, 0, FAIL_CLOSED_RETRY_SECONDS, true);
            }
            return new Decision(true, 1, 0L, true);
        }
    }

    @Override
    public void resetAll() {
        try {
            executor.clearNamespace(KEY_PREFIX);
        } catch (RuntimeException ex) {
            LOG.warnf("RATELIMIT_REDIS_RESET_FAILED error=%s", ex.getClass().getSimpleName());
        }
    }

    @Override
    public boolean isHealthy() {
        try {
            return executor.ping();
        } catch (RuntimeException ex) {
            LOG.warnf("RATELIMIT_REDIS_HEALTH_DOWN error=%s", ex.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public String backendName() {
        return "redis";
    }

    public static String buildHashedKey(String bucket, String rawKey) {
        String safeBucket = bucket.replaceAll("[^a-zA-Z0-9_-]", "");
        if (safeBucket.isEmpty()) {
            safeBucket = "default";
        }
        return KEY_PREFIX + safeBucket + ":" + sha256Hex(rawKey).substring(0, 24);
    }

    private static String extractBucket(String key) {
        if (key == null || key.isBlank()) {
            return "default";
        }
        int idx = key.indexOf(':');
        return idx > 0 ? key.substring(0, idx).trim().toLowerCase() : key.trim().toLowerCase();
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 indisponível na JVM", ex);
        }
    }

    static final class QuarkusRedisScriptExecutor implements RedisScriptExecutor {
        private final RedisDataSource dataSource;

        QuarkusRedisScriptExecutor(RedisDataSource dataSource) {
            this.dataSource = dataSource;
        }

        @Override
        public long[] evalSlidingWindow(String redisKey, long nowMs, long windowMs, int maxRequests, String member) {
            Response resp = dataSource.execute(
                    Command.EVAL,
                    SLIDING_WINDOW_LUA,
                    "1",
                    redisKey,
                    String.valueOf(nowMs),
                    String.valueOf(windowMs),
                    String.valueOf(maxRequests),
                    member);
            if (resp == null || resp.size() < 3) {
                throw new IllegalStateException("Resposta inesperada do Redis EVAL");
            }
            return new long[]{
                    resp.get(0).toLong(),
                    resp.get(1).toLong(),
                    resp.get(2).toLong()
            };
        }

        @Override
        public boolean ping() {
            Response resp = dataSource.execute(Command.PING);
            return resp != null && "PONG".equalsIgnoreCase(resp.toString());
        }

        @Override
        public void clearNamespace(String keyPrefix) {
            Iterable<String> keys = dataSource.key().keys(keyPrefix + "*");
            for (String key : keys) {
                dataSource.key().del(key);
            }
        }
    }
}
