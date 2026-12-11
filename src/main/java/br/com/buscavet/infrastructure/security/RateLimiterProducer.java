package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.repository.RateLimiter;
import io.quarkus.redis.datasource.RedisDataSource;
import io.quarkus.runtime.LaunchMode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Produtor CDI do {@link RateLimiter} com validação fail-fast em produção.
 * Quando buscavet.ratelimit.backend=redis, exige BUSCAVET_REDIS_URL configurado
 * e nunca faz fallback silencioso para memória local.
 */
@ApplicationScoped
public class RateLimiterProducer {
    private static final Logger LOG = Logger.getLogger(RateLimiterProducer.class);

    @Inject
    Instance<RedisDataSource> redisDataSource;

    @ConfigProperty(name = "buscavet.ratelimit.backend", defaultValue = "memory")
    String backend;

    @ConfigProperty(name = "quarkus.redis.hosts")
    Optional<String> redisHosts;

    @ConfigProperty(name = "buscavet.ratelimit.fail-closed-buckets", defaultValue = "auth,admin-reload")
    String failClosedBucketsRaw;

    @Produces
    @ApplicationScoped
    public RateLimiter produceRateLimiter() {
        String normalized = backend == null ? "memory" : backend.trim().toLowerCase(Locale.ROOT);
        Set<String> failClosedBuckets = parseBuckets(failClosedBucketsRaw);

        if ("redis".equals(normalized)) {
            validateRedisConfig(redisHosts.orElse(""), LaunchMode.current());
            if (!redisDataSource.isResolvable()) {
                throw new IllegalStateException(
                        "Rate limiting configurado para Redis, mas RedisDataSource não está disponível.");
            }
            LOG.infof("RateLimiter inicializado com backend distribuído REDIS (failClosedBuckets=%s)", failClosedBuckets);
            return new RedisSlidingWindowRateLimiter(redisDataSource.get(), failClosedBuckets);
        }

        if ("memory".equals(normalized)) {
            if (LaunchMode.current() == LaunchMode.NORMAL) {
                LOG.warn("RateLimiter configurado em modo MEMORY (adequado apenas para instância única). "
                        + "Para múltiplas réplicas em produção, defina BUSCAVET_RATELIMIT_BACKEND=redis e BUSCAVET_REDIS_URL.");
            }
            return new SlidingWindowRateLimiter();
        }

        throw new IllegalStateException(
                "Valor inválido para buscavet.ratelimit.backend: '" + backend + "'. Valores suportados: redis, memory.");
    }

    public static void validateRedisConfig(String hosts, LaunchMode mode) {
        if (hosts == null || hosts.isBlank()) {
            throw new IllegalStateException(
                    "BUSCAVET_REDIS_URL (quarkus.redis.hosts) é obrigatório quando buscavet.ratelimit.backend=redis "
                            + "(fallback silencioso para memória é proibido).");
        }
        String trimmed = hosts.trim();
        if (!trimmed.startsWith("redis://") && !trimmed.startsWith("rediss://") && !trimmed.startsWith("unix://")) {
            throw new IllegalStateException(
                    "BUSCAVET_REDIS_URL deve utilizar esquema redis:// ou rediss:// (TLS recomendado em produção).");
        }
        if (mode == LaunchMode.NORMAL && trimmed.contains("localhost")) {
            LOG.warn("BUSCAVET_REDIS_URL aponta para localhost em LaunchMode.NORMAL — verifique a configuração de produção.");
        }
    }

    private static Set<String> parseBuckets(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of("auth", "admin-reload");
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .map(s -> s.toLowerCase(Locale.ROOT))
                .filter(s -> !s.isBlank())
                .collect(Collectors.toUnmodifiableSet());
    }
}
