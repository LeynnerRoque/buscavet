package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.model.templates.RateLimitDecision;
import br.com.buscavet.domain.port.LoginRateLimiter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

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
    private volatile Clock clock = Clock.systemUTC();

    private final ConcurrentHashMap<String, Bucket> accountOriginBuckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Bucket> ipBuckets = new ConcurrentHashMap<>();

    @Inject
    public InMemoryLoginRateLimiter(
            @ConfigProperty(name = "buscavet.auth.rate-limit.max-failures", defaultValue = "5") int maxFailures,
            @ConfigProperty(name = "buscavet.auth.rate-limit.window-seconds", defaultValue = "900") long windowSeconds,
            @ConfigProperty(name = "buscavet.auth.rate-limit.lockout-seconds", defaultValue = "900") long lockoutSeconds,
            @ConfigProperty(name = "buscavet.auth.rate-limit.max-failures-per-ip", defaultValue = "25") int maxFailuresPerIp) {
        this.maxFailures = Math.max(1, maxFailures);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.lockoutSeconds = Math.max(1L, lockoutSeconds);
        this.maxFailuresPerIp = Math.max(this.maxFailures, maxFailuresPerIp);
    }

    /**
     * Test hook to supply a controllable Clock without relying on Thread.sleep.
     */
    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Override
    public RateLimitDecision checkAllowed(String normalizedEmail, String clientOrigin) {
        Instant now = Instant.now(clock);
        String origin = normalizeOrigin(clientOrigin);
        String accountKey = buildCompositeKey(normalizedEmail, origin);

        RateLimitDecision compositeDecision = inspectBucket(accountOriginBuckets.get(accountKey), now, maxFailures);
        if (!compositeDecision.allowed()) {
            return compositeDecision;
        }
        RateLimitDecision ipDecision = inspectBucket(ipBuckets.get(origin), now, maxFailuresPerIp);
        if (!ipDecision.allowed()) {
            return ipDecision;
        }
        return RateLimitDecision.allow(Math.min(compositeDecision.remainingAttempts(), ipDecision.remainingAttempts()));
    }

    @Override
    public RateLimitDecision recordFailure(String normalizedEmail, String clientOrigin) {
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
    }

    @Override
    public void recordSuccess(String normalizedEmail, String clientOrigin) {
        String origin = normalizeOrigin(clientOrigin);
        String accountKey = buildCompositeKey(normalizedEmail, origin);
        accountOriginBuckets.remove(accountKey);
    }

    @Override
    public void reset() {
        accountOriginBuckets.clear();
        ipBuckets.clear();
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
            ConcurrentHashMap<String, Bucket> map,
            String key,
            Instant now,
            int limit) {
        Bucket bucket = map.computeIfAbsent(key, k -> new Bucket());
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
