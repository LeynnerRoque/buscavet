package br.com.buscavet.security;

import br.com.buscavet.domain.repository.RateLimiter;
import br.com.buscavet.infrastructure.security.RateLimiterProducer;
import br.com.buscavet.infrastructure.security.RedisSlidingWindowRateLimiter;
import io.quarkus.runtime.LaunchMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.BufferedInputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Testes do Rate Limiter Distribuído com Redis (BV-SEC-010):
 * - Duas réplicas compartilhando o mesmo estado atômico;
 * - Concorrência multi-thread sem condição de corrida;
 * - Expiração de chaves (TTL);
 * - Higiene de chaves (zero PII/IP/token em texto puro);
 * - Política explícita em indisponibilidade: FAIL-CLOSED em auth/admin-reload e FAIL-OPEN em geocoding;
 * - Recuperação automática após reconexão;
 * - Validação fail-fast de BUSCAVET_REDIS_URL (proíbe fallback silencioso);
 * - Teste de integração real contra Redis 7 via Testcontainers quando Docker estiver ativo (ex.: CI).
 */
class RedisRateLimiterTest {

    static boolean isDockerAvailable() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Test
    void enforcesSharedLimitAcrossTwoReplicasWithConcurrencyTtlOutageAndRecovery() throws Exception {
        SharedAtomicRedisBackend sharedRedis = new SharedAtomicRedisBackend();
        Set<String> failClosed = Set.of("auth", "admin-reload");

        RedisSlidingWindowRateLimiter replicaA = new RedisSlidingWindowRateLimiter(sharedRedis, failClosed);
        RedisSlidingWindowRateLimiter replicaB = new RedisSlidingWindowRateLimiter(sharedRedis, failClosed);

        assertEquals("redis", replicaA.backendName());
        assertTrue(replicaA.isHealthy());

        // 1. Higiene de chaves: IP/token nunca aparece em texto puro na chave Redis
        String hashedKey = RedisSlidingWindowRateLimiter.buildHashedKey("auth", "auth:203.0.113.42");
        assertTrue(hashedKey.startsWith("buscavet:rl:auth:"));
        assertFalse(hashedKey.contains("203.0.113.42"));

        // 2. Duas réplicas compartilhando o mesmo limite (5 req / 2s) com 20 threads concorrentes
        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<Callable<RateLimiter.Decision>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            RedisSlidingWindowRateLimiter target = (i % 2 == 0) ? replicaA : replicaB;
            tasks.add(() -> target.tryConsume("auth:203.0.113.42", 5, 2));
        }
        List<Future<RateLimiter.Decision>> futures = pool.invokeAll(tasks);
        pool.shutdown();

        long allowedCount = 0;
        long blockedCount = 0;
        for (Future<RateLimiter.Decision> f : futures) {
            RateLimiter.Decision d = f.get();
            if (d.allowed()) {
                allowedCount++;
            } else {
                blockedCount++;
                assertTrue(d.retryAfterSeconds() >= 1L, "Bloqueio deve informar Retry-After >= 1s");
                assertFalse(d.backendUnavailable());
            }
        }
        assertEquals(5L, allowedCount, "Duas réplicas concorrentes devem aprovar exatamente o limite (5)");
        assertEquals(15L, blockedCount, "Requisições excedentes devem ser bloqueadas atomicamente");

        // 3. Isolamento entre rotas/usuários: outro IP ou outra rota não sofre bloqueio indevido
        assertTrue(replicaB.tryConsume("auth:198.51.100.7", 5, 2).allowed());
        assertTrue(replicaB.tryConsume("geocoding:203.0.113.42", 5, 2).allowed());

        // 4. Expiração de chaves (TTL): após janela de 2s, novo consumo é permitido
        sharedRedis.advanceClockMs(2100L);
        assertTrue(replicaA.tryConsume("auth:203.0.113.42", 5, 2).allowed(), "Após TTL a chave deve expirar");

        // 5. Indisponibilidade do Redis: FAIL-CLOSED em auth/admin-reload e FAIL-OPEN em geocoding
        sharedRedis.setOffline(true);
        assertFalse(replicaA.isHealthy());

        RateLimiter.Decision authDown = replicaA.tryConsume("auth:203.0.113.42", 5, 60);
        assertFalse(authDown.allowed(), "Rota sensível 'auth' deve operar FAIL-CLOSED quando Redis cai");
        assertTrue(authDown.backendUnavailable());
        assertTrue(authDown.retryAfterSeconds() >= 1L);

        RateLimiter.Decision adminDown = replicaB.tryConsume("admin-reload:203.0.113.42", 3, 60);
        assertFalse(adminDown.allowed(), "Rota 'admin-reload' deve operar FAIL-CLOSED quando Redis cai");
        assertTrue(adminDown.backendUnavailable());

        RateLimiter.Decision geoDown = replicaA.tryConsume("geocoding:203.0.113.42", 30, 60);
        assertTrue(geoDown.allowed(), "Rota pública 'geocoding' deve operar FAIL-OPEN quando Redis cai");
        assertTrue(geoDown.backendUnavailable());

        // 6. Recuperação após reconexão do Redis
        sharedRedis.setOffline(false);
        assertTrue(replicaA.isHealthy());
        assertTrue(replicaA.tryConsume("auth:198.51.100.88", 5, 60).allowed());
    }

    @Test
    void rejectsMissingOrInvalidRedisUrlWithoutSilentFallback() {
        assertThrows(IllegalStateException.class, () ->
                RateLimiterProducer.validateRedisConfig("", LaunchMode.NORMAL));
        assertThrows(IllegalStateException.class, () ->
                RateLimiterProducer.validateRedisConfig("http://redis.internal:6379", LaunchMode.NORMAL));
        RateLimiterProducer.validateRedisConfig("rediss://redis.buscavet.internal:6379", LaunchMode.NORMAL);
    }

    @Test
    @EnabledIf("isDockerAvailable")
    void validatesAtomicLuaScriptAgainstRealRedis7Container() throws Exception {
        try (GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine"))
                .withExposedPorts(6379)) {
            redis.start();
            String host = redis.getHost();
            int port = redis.getMappedPort(6379);

            RedisSlidingWindowRateLimiter.RedisScriptExecutor rawResp = new DirectRespRedisExecutor(host, port);
            RedisSlidingWindowRateLimiter replica1 = new RedisSlidingWindowRateLimiter(rawResp, Set.of("auth", "admin-reload"));
            RedisSlidingWindowRateLimiter replica2 = new RedisSlidingWindowRateLimiter(rawResp, Set.of("auth", "admin-reload"));

            assertTrue(replica1.isHealthy());
            assertTrue(replica1.tryConsume("auth:real-redis-test", 2, 10).allowed());
            assertTrue(replica2.tryConsume("auth:real-redis-test", 2, 10).allowed());
            RateLimiter.Decision blocked = replica1.tryConsume("auth:real-redis-test", 2, 10);
            assertFalse(blocked.allowed());
            assertTrue(blocked.retryAfterSeconds() >= 1L);
        }
    }

    /**
     * Simulador atômico fiel à semântica do script Lua ZSET (ZREMRANGEBYSCORE/ZCARD/ZADD/PEXPIRE)
     * com relógio avançável e simulação de queda/reconexão para testes determinísticos locais.
     */
    private static final class SharedAtomicRedisBackend implements RedisSlidingWindowRateLimiter.RedisScriptExecutor {
        private final Map<String, TreeMap<Long, List<String>>> zsets = new ConcurrentHashMap<>();
        private final AtomicBoolean offline = new AtomicBoolean(false);
        private volatile long clockOffsetMs = 0L;

        void setOffline(boolean value) {
            offline.set(value);
        }

        void advanceClockMs(long deltaMs) {
            clockOffsetMs += deltaMs;
        }

        @Override
        public synchronized long[] evalSlidingWindow(String redisKey, long nowMs, long windowMs, int maxRequests, String member) {
            if (offline.get()) {
                throw new IllegalStateException("Redis connection refused");
            }
            long effectiveNow = nowMs + clockOffsetMs;
            long cutoff = effectiveNow - windowMs;
            TreeMap<Long, List<String>> zset = zsets.computeIfAbsent(redisKey, ignored -> new TreeMap<>());
            zset.headMap(cutoff, true).clear();

            int current = zset.values().stream().mapToInt(List::size).sum();
            if (current >= maxRequests) {
                long oldest = zset.isEmpty() ? effectiveNow : zset.firstKey();
                long retryMs = Math.max(1000L, (oldest + windowMs) - effectiveNow);
                long retrySec = (retryMs + 999L) / 1000L;
                return new long[]{0L, 0L, retrySec};
            }

            zset.computeIfAbsent(effectiveNow, ignored -> new ArrayList<>()).add(member);
            long remaining = Math.max(0L, maxRequests - current - 1L);
            return new long[]{1L, remaining, 0L};
        }

        @Override
        public boolean ping() {
            if (offline.get()) {
                throw new IllegalStateException("Redis connection refused");
            }
            return true;
        }

        @Override
        public synchronized void clearNamespace(String keyPrefix) {
            zsets.keySet().removeIf(k -> k.startsWith(keyPrefix));
        }
    }

    /**
     * Cliente RESP2 minimalista usado apenas no teste de integração com container Redis 7 real.
     */
    private static final class DirectRespRedisExecutor implements RedisSlidingWindowRateLimiter.RedisScriptExecutor {
        private final String host;
        private final int port;

        DirectRespRedisExecutor(String host, int port) {
            this.host = host;
            this.port = port;
        }

        @Override
        public long[] evalSlidingWindow(String redisKey, long nowMs, long windowMs, int maxRequests, String member) {
            String resp = sendResp(
                    "EVAL",
                    RedisSlidingWindowRateLimiter.SLIDING_WINDOW_LUA,
                    "1",
                    redisKey,
                    String.valueOf(nowMs),
                    String.valueOf(windowMs),
                    String.valueOf(maxRequests),
                    member);
            String[] lines = resp.split("\r\n");
            if (lines.length < 4 || !lines[0].startsWith("*3")) {
                throw new IllegalStateException("Resposta Redis inválida: " + resp);
            }
            return new long[]{
                    Long.parseLong(lines[1].substring(1)),
                    Long.parseLong(lines[2].substring(1)),
                    Long.parseLong(lines[3].substring(1))
            };
        }

        @Override
        public boolean ping() {
            return sendResp("PING").contains("PONG");
        }

        @Override
        public void clearNamespace(String keyPrefix) {
            sendResp("FLUSHDB");
        }

        private String sendResp(String... args) {
            try (Socket socket = new Socket(host, port)) {
                socket.setSoTimeout(3000);
                StringBuilder cmd = new StringBuilder("*").append(args.length).append("\r\n");
                for (String arg : args) {
                    byte[] bytes = arg.getBytes(StandardCharsets.UTF_8);
                    cmd.append("$").append(bytes.length).append("\r\n").append(arg).append("\r\n");
                }
                OutputStream out = socket.getOutputStream();
                out.write(cmd.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                BufferedInputStream in = new BufferedInputStream(socket.getInputStream());
                byte[] buf = new byte[4096];
                int n = in.read(buf);
                return n <= 0 ? "" : new String(buf, 0, n, StandardCharsets.UTF_8);
            } catch (Exception ex) {
                throw new IllegalStateException("Falha de comunicação com Redis", ex);
            }
        }
    }
}
