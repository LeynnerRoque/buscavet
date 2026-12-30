package br.com.buscavet.application.service;

import br.com.buscavet.domain.model.templates.VerifiedSession;
import br.com.buscavet.domain.repository.RevokedSessionRepository;
import io.quarkus.runtime.configuration.ConfigUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class SessionTokenService {
    private static final String HMAC_ALG = "HmacSHA256";
    private static final int MIN_SECRET_BYTES = 32;
    private static final int MIN_DISTINCT_CHARS = 8;
    private static final List<String> FORBIDDEN_PROD_PATTERNS = List.of(
            "dev-only",
            "local-dev",
            "test-only",
            "change-in-production",
            "changeme",
            "placeholder",
            "default-secret",
            "secret-key",
            "buscavet-dev",
            "example");

    private final byte[] secretBytes;
    private final long ttlSeconds;
    private final RevokedSessionRepository revokedSessionRepository;
    private volatile Clock clock = Clock.systemUTC();

    @Inject
    public SessionTokenService(
            @ConfigProperty(name = "buscavet.auth.jwt-secret") String secret,
            @ConfigProperty(name = "buscavet.auth.token-ttl-seconds", defaultValue = "86400") long ttlSeconds,
            RevokedSessionRepository revokedSessionRepository) {
        this(secret, ttlSeconds, revokedSessionRepository, isProductionProfile());
    }

    public SessionTokenService(
            String secret,
            long ttlSeconds,
            RevokedSessionRepository revokedSessionRepository,
            boolean productionMode) {
        this.secretBytes = validateSecret(secret, productionMode);
        this.ttlSeconds = ttlSeconds;
        this.revokedSessionRepository = revokedSessionRepository;
    }

    private static boolean isProductionProfile() {
        List<String> profiles = ConfigUtils.getProfiles();
        return profiles.contains("prod") || (!profiles.contains("dev") && !profiles.contains("test"));
    }

    /**
     * Validates cryptographic strength and rejects empty, short, low-entropy, or
     * placeholder secrets.
     * Never includes the secret value in exception messages or logs.
     */
    public static byte[] validateSecret(String secret, boolean productionMode) {
        return validateSecret(secret, productionMode, "BUSCAVET_JWT_SECRET");
    }

    /**
     * Validates cryptographic strength for a named secret environment variable.
     * Never includes the secret value in exception messages or logs.
     */
    public static byte[] validateSecret(String secret, boolean productionMode, String envVarName) {
        String label = (envVarName == null || envVarName.isBlank()) ? "BUSCAVET_JWT_SECRET" : envVarName.trim();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    label + " não configurado. Defina uma chave criptográfica forte antes de iniciar a aplicação.");
        }
        String trimmed = secret.trim();
        byte[] bytes = trimmed.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    label + " inválido: a chave deve ter no mínimo 32 bytes (256 bits).");
        }
        long distinctChars = trimmed.chars().distinct().count();
        if (distinctChars < MIN_DISTINCT_CHARS) {
            throw new IllegalStateException(
                    label + " inválido: entropia insuficiente para chave criptográfica.");
        }
        if (productionMode) {
            String lower = trimmed.toLowerCase(Locale.ROOT);
            for (String forbidden : FORBIDDEN_PROD_PATTERNS) {
                if (lower.contains(forbidden)) {
                    throw new IllegalStateException(
                            label + " inválido para produção: chave padrão ou placeholder não permitida.");
                }
            }
        }
        return bytes;
    }

    /**
     * Test hook for deterministic expiration and revocation tests.
     */
    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public String issueToken(Long accountId, String email) {
        return issueToken(accountId, email, 1L);
    }

    public String issueToken(Long accountId, String email, long credentialsVersion) {
        long expiresAt = Instant.now(clock).getEpochSecond() + ttlSeconds;
        String sessionId = UUID.randomUUID().toString();
        long safeVersion = Math.max(1L, credentialsVersion);
        String emailB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(email.getBytes(StandardCharsets.UTF_8));
        String payload = accountId + ":" + emailB64 + ":" + expiresAt + ":" + sessionId + ":" + safeVersion;
        String payloadB64 = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signature = sign(payloadB64);
        return payloadB64 + "." + signature;
    }

    public Optional<VerifiedSession> verify(String token) {
        Optional<VerifiedSession> parsed = parseAndVerifySignature(token, true);
        if (parsed.isEmpty()) {
            return Optional.empty();
        }
        VerifiedSession session = parsed.get();
        if (revokedSessionRepository.isRevoked(session.sessionId())) {
            return Optional.empty();
        }
        return Optional.of(session);
    }

    public Long verifyAndExtractAccountId(String token) {
        return verify(token).map(VerifiedSession::accountId).orElse(null);
    }

    /**
     * Revokes a single session on the server side without affecting other active
     * sessions of the same user.
     * Stores only the sessionId (UUID or SHA-256 hash for legacy tokens), never the
     * raw token.
     */
    public boolean revokeToken(String token) {
        Optional<VerifiedSession> parsed = parseAndVerifySignature(token, false);
        if (parsed.isEmpty()) {
            return false;
        }
        VerifiedSession session = parsed.get();
        Instant now = Instant.now(clock);
        revokedSessionRepository.revoke(session.sessionId(), session.accountId(), now, session.expiresAt());
        revokedSessionRepository.deleteExpiredBefore(now);
        return true;
    }

    private Optional<VerifiedSession> parseAndVerifySignature(String token, boolean enforceExpiration) {
        if (token == null || token.isBlank() || !token.contains(".")) {
            return Optional.empty();
        }
        String[] parts = token.trim().split("\\.", 2);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            return Optional.empty();
        }
        String payloadB64 = parts[0];
        String signature = parts[1];
        String expectedSignature = sign(payloadB64);
        if (!MessageDigest.isEqual(signature.getBytes(StandardCharsets.UTF_8),
                expectedSignature.getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(payloadB64), StandardCharsets.UTF_8);
            String[] fields = decoded.split(":");
            if (fields.length < 3 || fields.length > 5) {
                return Optional.empty();
            }
            Long accountId = Long.parseLong(fields[0]);
            String email = new String(Base64.getUrlDecoder().decode(fields[1]), StandardCharsets.UTF_8);
            long expiresAtEpoch = Long.parseLong(fields[2]);
            Instant expiresAt = Instant.ofEpochSecond(expiresAtEpoch);
            if (enforceExpiration && Instant.now(clock).getEpochSecond() > expiresAtEpoch) {
                return Optional.empty();
            }
            String sessionId = fields.length >= 4 && !fields[3].isBlank()
                    ? fields[3]
                    : "legacy:" + sha256Hex(token.trim());
            long credentialsVersion = 1L;
            if (fields.length == 5) {
                credentialsVersion = Long.parseLong(fields[4]);
                if (credentialsVersion < 1L) {
                    return Optional.empty();
                }
            }
            return Optional.of(new VerifiedSession(accountId, email, sessionId, expiresAt, credentialsVersion));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALG));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to sign session token", ex);
        }
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to hash legacy session token", ex);
        }
    }
}
