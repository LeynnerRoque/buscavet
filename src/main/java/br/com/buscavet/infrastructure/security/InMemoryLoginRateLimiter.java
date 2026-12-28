package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.model.templates.RateLimitDecision;
import br.com.buscavet.domain.port.LoginRateLimiter;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Ticker;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Locale;

/**
 * Thread-safe sliding-window login rate limiter with temporary lockout.
 *
 * Scope & deployment note:
 * This adapter stores counters in local JVM memory and is intended for single-instance deployments and tests.
 * For multi-instance horizontal scaling, replace or supplement this adapter behind the {@link LoginRateLimiter}
 * port with a shared store (e.g. Redis or PostgreSQL).
 *
 * Anti-lockout-DoS design:
 * Primary lockout key combines normalized email + client origin (IP), so a remote attacker cannot lock out
 * a legitimate user from a different IP. A higher secondary threshold protects against credential stuffing from a single IP.
 */
@ApplicationScoped
@Slf4j
public class InMemoryLoginRateLimiter implements LoginRateLimiter {

    private final int maxFailures;
    private final long windowSeconds;
    private final long lockoutSeconds;
    private final int maxFailuresPerIp;
    private final long maxBuckets;
    private volatile Clock clock = Clock.systemUTC();

    private final Cache<String, Bucket> accountOriginBuckets;
    private final Cache<String, Bucket> ipBuckets;

    @Inject
    public InMemoryLoginRateLimiter(
            @ConfigProperty(name = "buscavet.auth.rate-limit.max-failures", defaultValue = "5") int maxFailures,
            @ConfigProperty(name = "buscavet.auth.rate-limit.window-seconds", defaultValue = "900") long windowSeconds,
            @ConfigProperty(name = "buscavet.auth.rate-limit.lockout-seconds", defaultValue = "900") long lockoutSeconds,
            @ConfigProperty(name = "buscavet.auth.rate-limit.max-failures-per-ip", defaultValue = "25") int maxFailuresPerIp,
            @ConfigProperty(name = "buscavet.auth.rate-limit.max-buckets", defaultValue = "10000") long maxBuckets) {
        this.maxFailures = Math.max(1, maxFailures);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.lockoutSeconds = Math.max(1L, lockoutSeconds);
        this.maxFailuresPerIp = Math.max(this.maxFailures, maxFailuresPerIp);
        this.maxBuckets = Math.max(10L, maxBuckets);
        Duration expiration = Duration.ofSeconds(Math.max(2L, this.windowSeconds + this.lockoutSeconds));
        Ticker clockTicker = () -> {
            Instant now = Instant.now(this.clock);
            return now.getEpochSecond() * 1_000_000_000L + now.getNano();
        };
        this.accountOriginBuckets = Caffeine.newBuilder()
                .maximumSize(this.maxBuckets)
                .expireAfterAccess(expiration)
                .ticker(clockTicker)
                .build();
        this.ipBuckets = Caffeine.newBuilder()
                .maximumSize(this.maxBuckets)
                .expireAfterAccess(expiration)
                .ticker(clockTicker)
                .build();
    }

    /**
     * Test hook to supply a controllable Clock without relying on Thread.sleep.
     */
    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public long estimatedAccountBucketCount() {
        accountOriginBuckets.cleanUp();
        return accountOriginBuckets.estimatedSize();
    }

    public long estimatedIpBucketCount() {
        ipBuckets.cleanUp();
        return ipBuckets.estimatedSize();
    }

    public long getMaxBuckets() {
        return maxBuckets;
    }

    @Override
    public RateLimitDecision checkAllowed(String normalizedEmail, String clientOrigin) {
        try {
            Instant now = Instant.now(clock);
            String origin = normalizeOrigin(clientOrigin);
            String accountKey = buildCompositeKey(normalizedEmail, origin);

            RateLimitDecision compositeDecision = inspectBucket(accountOriginBuckets.getIfPresent(accountKey), now, maxFailures);
            if (!compositeDecision.allowed()) {
                return compositeDecision;
            }
            RateLimitDecision ipDecision = inspectBucket(ipBuckets.getIfPresent(origin), now, maxFailuresPerIp);
            if (!ipDecision.allowed()) {
                return ipDecision;
            }
            return RateLimitDecision.allow(Math.min(compositeDecision.remainingAttempts(), ipDecision.remainingAttempts()));
        } catch (RuntimeException ex) {
            log.error("AUTH_RATE_LIMIT_FAIL_CLOSED operation=checkAllowed reason={}", ex.getClass().getSimpleName());
            return RateLimitDecision.block(lockoutSeconds);
        }
    }

    @Override
    public RateLimitDecision recordFailure(String normalizedEmail, String clientOrigin) {
        try {
            Instant now = Instant.now(clock);
            String origin = normalizeOrigin(clientOrigin);
            String accountKey = buildCompositeKey(normalizedEmail, origin);

            RateLimitDecision compositeDecision = recordInBucket(accountOriginBuckets, accountKey, now, maxFailures);
            RateLimitDecision ipDecision = recordInBucket(ipBuckets, origin, now, maxFailuresPerIp);

            if (!compositeDecision.allowed()) {
                log.warn("AUTH_LOGIN_RATE_LIMITED scope=account_origin emailHash={} origin={} retryAfterSeconds={}",
                        hashForLog(normalizedEmail), origin, compositeDecision.retryAfterSeconds());
                return compositeDecision;
            }
            if (!ipDecision.allowed()) {
                log.warn("AUTH_LOGIN_RATE_LIMITED scope=origin origin={} retryAfterSeconds={}",
                        origin, ipDecision.retryAfterSeconds());
                return ipDecision;
            }
            return RateLimitDecision.allow(Math.min(compositeDecision.remainingAttempts(), ipDecision.remainingAttempts()));
        } catch (RuntimeException ex) {
            log.error("AUTH_RATE_LIMIT_FAIL_CLOSED operation=recordFailure reason={}", ex.getClass().getSimpleName());
            return RateLimitDecision.block(lockoutSeconds);
        }
    }

    @Override
    public void recordSuccess(String normalizedEmail, String clientOrigin) {
        String origin = normalizeOrigin(clientOrigin);
        String accountKey = buildCompositeKey(normalizedEmail, origin);
        accountOriginBuckets.invalidate(accountKey);
    }

    @Override
    public void reset() {
        accountOriginBuckets.invalidateAll();
        ipBuckets.invalidateAll();
        accountOriginBuckets.cleanUp();
        ipBuckets.cleanUp();
    }

    private RateLimitDecision inspectBucket(Bucket bucket, Instant now, int limit) {
        if (bucket == null) {
            return RateLimitDecision.allow(limit);
        }
        synchronized (bucket) {
            pruneOldAttempts(bucket, now);
            if (bucket.blockedUntil != null && now.isBefore(bucket.blockedUntil)) {
                long retryAfter = Math.max(1L, bucket.blockedUntil.getEpochSecond() - now.getEpochSecond());
                return RateLimitDecision.block(retryAfter);
            }
            if (bucket.blockedUntil != null && !now.isBefore(bucket.blockedUntil)) {
                bucket.blockedUntil = null;
                bucket.failures.clear();
            }
            return RateLimitDecision.allow(Math.max(0, limit - bucket.failures.size()));
        }
    }

    private RateLimitDecision recordInBucket(
            Cache<String, Bucket> cache,
            String key,
            Instant now,
            int limit) {
        Bucket bucket = cache.get(key, k -> new Bucket());
        synchronized (bucket) {
            pruneOldAttempts(bucket, now);
            if (bucket.blockedUntil != null && now.isBefore(bucket.blockedUntil)) {
                long retryAfter = Math.max(1L, bucket.blockedUntil.getEpochSecond() - now.getEpochSecond());
                return RateLimitDecision.block(retryAfter);
            }
            if (bucket.blockedUntil != null && !now.isBefore(bucket.blockedUntil)) {
                bucket.blockedUntil = null;
                bucket.failures.clear();
            }
            bucket.failures.addLast(now);
            if (bucket.failures.size() >= limit) {
                bucket.blockedUntil = now.plusSeconds(lockoutSeconds);
                if (bucket.failures.size() > limit) {
                    return RateLimitDecision.block(lockoutSeconds);
                }
                return RateLimitDecision.allow(0);
            }
            return RateLimitDecision.allow(Math.max(0, limit - bucket.failures.size()));
        }
    }

    private void pruneOldAttempts(Bucket bucket, Instant now) {
        Instant cutoff = now.minusSeconds(windowSeconds);
        while (!bucket.failures.isEmpty() && !bucket.failures.peekFirst().isAfter(cutoff)) {
            bucket.failures.pollFirst();
        }
    }

    private static String normalizeOrigin(String origin) {
        if (origin == null || origin.isBlank()) {
            return "unknown";
        }
        return origin.trim().toLowerCase(Locale.ROOT);
    }

    private static String buildCompositeKey(String normalizedEmail, String origin) {
        String emailPart = normalizedEmail == null ? "" : normalizedEmail.trim().toLowerCase(Locale.ROOT);
        return emailPart + "|" + origin;
    }

    private static String hashForLog(String value) {
        if (value == null || value.isBlank()) {
            return "empty";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (Exception ex) {
            return "hash_err";
        }
    }

    private static final class Bucket {
        final Deque<Instant> failures = new ArrayDeque<>();
        Instant blockedUntil;
    }
}
