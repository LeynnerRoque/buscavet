package br.com.buscavet.infrastructure.security;

import br.com.buscavet.domain.model.templates.RateLimitDecision;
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
 * Thread-safe sliding-window rate limiter dedicated to password recovery endpoints.
 *
 * Security design:
 * - Fail-closed on unexpected internal error.
 * - Bounded Caffeine caches prevent memory exhaustion (OOM DoS).
 * - Enforces temporary per-IP and per-normalized-email limits BEFORE DB lookup to avoid
 *   account enumeration and prevent permanent lockout by third parties.
 * - Single-instance JVM memory scope; for multi-instance horizontal scaling, migrate to Redis/PostgreSQL.
 */
@ApplicationScoped
@Slf4j
public class PasswordRecoveryRateLimiter {

    private volatile int maxForgotPerEmailIp;
    private volatile int maxForgotPerEmail;
    private volatile int maxForgotPerIp;
    private volatile int maxValidatePerIp;
    private volatile int maxConfirmPerIp;
    private final long windowSeconds;
    private volatile Clock clock = Clock.systemUTC();

    private final Cache<String, Deque<Instant>> forgotEmailIpBuckets;
    private final Cache<String, Deque<Instant>> forgotEmailBuckets;
    private final Cache<String, Deque<Instant>> forgotIpBuckets;
    private final Cache<String, Deque<Instant>> validateIpBuckets;
    private final Cache<String, Deque<Instant>> confirmIpBuckets;

    @Inject
    public PasswordRecoveryRateLimiter(
            @ConfigProperty(name = "buscavet.auth.password-reset.rate-limit.max-per-email-ip", defaultValue = "3") int maxForgotPerEmailIp,
            @ConfigProperty(name = "buscavet.auth.password-reset.rate-limit.max-per-email", defaultValue = "5") int maxForgotPerEmail,
            @ConfigProperty(name = "buscavet.auth.password-reset.rate-limit.max-per-ip", defaultValue = "10") int maxForgotPerIp,
            @ConfigProperty(name = "buscavet.auth.password-reset.rate-limit.max-validate-per-ip", defaultValue = "20") int maxValidatePerIp,
            @ConfigProperty(name = "buscavet.auth.password-reset.rate-limit.max-confirm-per-ip", defaultValue = "15") int maxConfirmPerIp,
            @ConfigProperty(name = "buscavet.auth.password-reset.rate-limit.window-seconds", defaultValue = "900") long windowSeconds,
            @ConfigProperty(name = "buscavet.auth.password-reset.rate-limit.max-buckets", defaultValue = "10000") long maxBuckets) {
        this.maxForgotPerEmailIp = Math.max(1, maxForgotPerEmailIp);
        this.maxForgotPerEmail = Math.max(this.maxForgotPerEmailIp, maxForgotPerEmail);
        this.maxForgotPerIp = Math.max(1, maxForgotPerIp);
        this.maxValidatePerIp = Math.max(1, maxValidatePerIp);
        this.maxConfirmPerIp = Math.max(1, maxConfirmPerIp);
        this.windowSeconds = Math.max(1L, windowSeconds);
        long safeMaxBuckets = Math.max(100L, maxBuckets);
        Duration expiration = Duration.ofSeconds(Math.max(60L, this.windowSeconds * 2));
        Ticker ticker = () -> {
            Instant now = Instant.now(this.clock);
            return now.getEpochSecond() * 1_000_000_000L + now.getNano();
        };
        this.forgotEmailIpBuckets = Caffeine.newBuilder().maximumSize(safeMaxBuckets).expireAfterAccess(expiration).ticker(ticker).build();
        this.forgotEmailBuckets = Caffeine.newBuilder().maximumSize(safeMaxBuckets).expireAfterAccess(expiration).ticker(ticker).build();
        this.forgotIpBuckets = Caffeine.newBuilder().maximumSize(safeMaxBuckets).expireAfterAccess(expiration).ticker(ticker).build();
        this.validateIpBuckets = Caffeine.newBuilder().maximumSize(safeMaxBuckets).expireAfterAccess(expiration).ticker(ticker).build();
        this.confirmIpBuckets = Caffeine.newBuilder().maximumSize(safeMaxBuckets).expireAfterAccess(expiration).ticker(ticker).build();
    }

    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void setLimitsForTest(int maxForgotPerEmail, int maxForgotPerIp, int maxConfirmPerIp) {
        setLimitsForTest(maxForgotPerEmail, maxForgotPerEmail, maxForgotPerIp, maxConfirmPerIp, maxConfirmPerIp);
    }

    public void setLimitsForTest(
            int maxForgotPerEmailIp,
            int maxForgotPerEmail,
            int maxForgotPerIp,
            int maxValidatePerIp,
            int maxConfirmPerIp
    ) {
        this.maxForgotPerEmailIp = Math.max(1, maxForgotPerEmailIp);
        this.maxForgotPerEmail = Math.max(this.maxForgotPerEmailIp, maxForgotPerEmail);
        this.maxForgotPerIp = Math.max(1, maxForgotPerIp);
        this.maxValidatePerIp = Math.max(1, maxValidatePerIp);
        this.maxConfirmPerIp = Math.max(1, maxConfirmPerIp);
    }

    public void reset() {
        forgotEmailIpBuckets.invalidateAll();
        forgotEmailBuckets.invalidateAll();
        forgotIpBuckets.invalidateAll();
        validateIpBuckets.invalidateAll();
        confirmIpBuckets.invalidateAll();
        forgotEmailIpBuckets.cleanUp();
        forgotEmailBuckets.cleanUp();
        forgotIpBuckets.cleanUp();
        validateIpBuckets.cleanUp();
        confirmIpBuckets.cleanUp();
    }

    public RateLimitDecision checkAndConsumeForgot(String normalizedEmail, String clientIp) {
        try {
            Instant now = Instant.now(clock);
            String ipKey = normalize(clientIp, "unknown");
            String emailKey = normalize(normalizedEmail, "empty");
            String emailIpKey = emailKey + "|" + ipKey;

            RateLimitDecision ipDecision = checkBucket(forgotIpBuckets, ipKey, now, maxForgotPerIp);
            if (!ipDecision.allowed()) {
                log.warn("AUTH_PASSWORD_RECOVERY_RATE_LIMITED scope=ip origin={} retryAfterSeconds={}",
                        ipKey, ipDecision.retryAfterSeconds());
                return ipDecision;
            }
            RateLimitDecision emailIpDecision = checkBucket(forgotEmailIpBuckets, emailIpKey, now, maxForgotPerEmailIp);
            if (!emailIpDecision.allowed()) {
                log.warn("AUTH_PASSWORD_RECOVERY_RATE_LIMITED scope=email_ip emailHash={} origin={} retryAfterSeconds={}",
                        hashForLog(emailKey), ipKey, emailIpDecision.retryAfterSeconds());
                return emailIpDecision;
            }
            RateLimitDecision emailDecision = checkBucket(forgotEmailBuckets, emailKey, now, maxForgotPerEmail);
            if (!emailDecision.allowed()) {
                log.warn("AUTH_PASSWORD_RECOVERY_RATE_LIMITED scope=email emailHash={} origin={} retryAfterSeconds={}",
                        hashForLog(emailKey), ipKey, emailDecision.retryAfterSeconds());
                return emailDecision;
            }

            recordAttempt(forgotIpBuckets, ipKey, now);
            recordAttempt(forgotEmailIpBuckets, emailIpKey, now);
            recordAttempt(forgotEmailBuckets, emailKey, now);
            int remaining = Math.min(
                    Math.max(0, ipDecision.remainingAttempts() - 1),
                    Math.min(
                            Math.max(0, emailIpDecision.remainingAttempts() - 1),
                            Math.max(0, emailDecision.remainingAttempts() - 1)
                    )
            );
            return RateLimitDecision.allow(remaining);
        } catch (RuntimeException ex) {
            log.error("AUTH_PASSWORD_RECOVERY_RATE_LIMIT_FAIL_CLOSED operation=forgot reason={}", ex.getClass().getSimpleName());
            return RateLimitDecision.block(windowSeconds);
        }
    }

    public RateLimitDecision checkAndConsumeValidateAttempt(String clientIp) {
        try {
            Instant now = Instant.now(clock);
            String ipKey = normalize(clientIp, "unknown");
            RateLimitDecision ipDecision = checkBucket(validateIpBuckets, ipKey, now, maxValidatePerIp);
            if (!ipDecision.allowed()) {
                log.warn("AUTH_PASSWORD_VALIDATE_RATE_LIMITED scope=ip origin={} retryAfterSeconds={}",
                        ipKey, ipDecision.retryAfterSeconds());
                return ipDecision;
            }
            recordAttempt(validateIpBuckets, ipKey, now);
            return RateLimitDecision.allow(Math.max(0, ipDecision.remainingAttempts() - 1));
        } catch (RuntimeException ex) {
            log.error("AUTH_PASSWORD_RECOVERY_RATE_LIMIT_FAIL_CLOSED operation=validate reason={}", ex.getClass().getSimpleName());
            return RateLimitDecision.block(windowSeconds);
        }
    }

    public RateLimitDecision checkAndConsumeResetAttempt(String clientIp) {
        try {
            Instant now = Instant.now(clock);
            String ipKey = normalize(clientIp, "unknown");
            RateLimitDecision ipDecision = checkBucket(confirmIpBuckets, ipKey, now, maxConfirmPerIp);
            if (!ipDecision.allowed()) {
                log.warn("AUTH_PASSWORD_RESET_RATE_LIMITED scope=ip origin={} retryAfterSeconds={}",
                        ipKey, ipDecision.retryAfterSeconds());
                return ipDecision;
            }
            recordAttempt(confirmIpBuckets, ipKey, now);
            return RateLimitDecision.allow(Math.max(0, ipDecision.remainingAttempts() - 1));
        } catch (RuntimeException ex) {
            log.error("AUTH_PASSWORD_RECOVERY_RATE_LIMIT_FAIL_CLOSED operation=reset reason={}", ex.getClass().getSimpleName());
            return RateLimitDecision.block(windowSeconds);
        }
    }

    private RateLimitDecision checkBucket(Cache<String, Deque<Instant>> cache, String key, Instant now, int limit) {
        Deque<Instant> timestamps = cache.get(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            prune(timestamps, now);
            if (timestamps.size() >= limit) {
                Instant oldest = timestamps.peekFirst();
                long retryAfter = oldest == null
                        ? windowSeconds
                        : Math.max(1L, windowSeconds - Duration.between(oldest, now).getSeconds());
                return RateLimitDecision.block(retryAfter);
            }
            return RateLimitDecision.allow(limit - timestamps.size());
        }
    }

    private void recordAttempt(Cache<String, Deque<Instant>> cache, String key, Instant now) {
        Deque<Instant> timestamps = cache.get(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            prune(timestamps, now);
            timestamps.addLast(now);
        }
    }

    private void prune(Deque<Instant> timestamps, Instant now) {
        Instant cutoff = now.minusSeconds(windowSeconds);
        while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
            timestamps.pollFirst();
        }
    }

    private static String normalize(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String hashForLog(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (Exception ex) {
            return "hash_err";
        }
    }
}
