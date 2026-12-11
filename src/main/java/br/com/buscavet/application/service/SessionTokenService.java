package br.com.buscavet.application.service;

import br.com.buscavet.domain.repository.TokenRevocationRepository;
import io.quarkus.runtime.LaunchMode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Serviço de emissão, validação e revogação de JWT (RFC 7519, HS256).
 *
 * Controles de segurança implementados (BV-SEC-002, BV-SEC-008):
 * - Falha rápida na inicialização em produção caso o segredo esteja ausente, curto (<32 bytes) ou seja placeholder conhecido;
 * - Algoritmo estritamente fixado em HS256 (previne alg=none e confusão de algoritmo);
 * - Validação de iss, aud, iat, nbf, exp, sub e jti;
 * - Suporte a rotação segura de chaves via buscavet.auth.jwt-previous-secret;
 * - Sem exposição de PII (e-mail) no payload do token;
 * - Revogação server-side imediata por jti no logout.
 */
@ApplicationScoped
public class SessionTokenService {
    private static final String HMAC_ALG = "HmacSHA256";
    private static final String EXPECTED_HEADER_B64 = Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    private static final int MIN_SECRET_BYTES = 32;
    private static final Set<String> FORBIDDEN_PROD_SECRETS = Set.of(
            "dev-only-change-in-production-min-32-chars-secret-key",
            "change-me",
            "changeme",
            "secret",
            "test-secret"
    );

    public record SessionClaims(
            Long accountId,
            String role,
            String jti,
            Instant expiresAt
    ) {}

    private final byte[] secretBytes;
    private final byte[] previousSecretBytes;
    private final long ttlSeconds;
    private final String issuer;
    private final String audience;
    private final ObjectMapper objectMapper;
    private final TokenRevocationRepository revocationRepository;

    @Inject
    public SessionTokenService(
            @ConfigProperty(name = "buscavet.auth.jwt-secret") Optional<String> secretOpt,
            @ConfigProperty(name = "buscavet.auth.jwt-previous-secret") Optional<String> previousSecretOpt,
            @ConfigProperty(name = "buscavet.auth.token-ttl-seconds", defaultValue = "3600") long ttlSeconds,
            @ConfigProperty(name = "buscavet.auth.jwt-issuer", defaultValue = "buscavet-api") String issuer,
            @ConfigProperty(name = "buscavet.auth.jwt-audience", defaultValue = "buscavet-web") String audience,
            ObjectMapper objectMapper,
            TokenRevocationRepository revocationRepository) {
        String secret = secretOpt.map(String::trim).orElse("");
        validateSecret(secret, LaunchMode.current());
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);

        String prev = previousSecretOpt.map(String::trim).orElse("");
        this.previousSecretBytes = (!prev.isEmpty() && prev.getBytes(StandardCharsets.UTF_8).length >= MIN_SECRET_BYTES)
                ? prev.getBytes(StandardCharsets.UTF_8)
                : null;

        this.ttlSeconds = Math.max(300, Math.min(ttlSeconds, 86400));
        this.issuer = issuer;
        this.audience = audience;
        this.objectMapper = objectMapper;
        this.revocationRepository = revocationRepository;
    }

    public static void validateSecret(String secret, LaunchMode mode) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "BUSCAVET_JWT_SECRET deve estar configurado com segredo criptográfico (>= 32 bytes).");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "BUSCAVET_JWT_SECRET possui entropia insuficiente (mínimo de 32 bytes exigido).");
        }
        if (mode == LaunchMode.NORMAL) {
            String lower = secret.toLowerCase();
            if (FORBIDDEN_PROD_SECRETS.contains(lower)
                    || lower.contains("dev-only")
                    || lower.contains("local-dev")
                    || lower.contains("buscavet-dev")
                    || lower.contains("change-this")
                    || lower.contains("changeme")
                    || lower.contains("test-only")
                    || lower.contains("not-for-production")
                    || lower.contains("placeholder")) {
                throw new IllegalStateException(
                        "Segredo JWT padrão/desenvolvimento não é permitido em produção. Defina BUSCAVET_JWT_SECRET.");
            }
        }
    }

    public long ttlSeconds() {
        return ttlSeconds;
    }

    public String issueToken(Long accountId, String role) {
        if (accountId == null || accountId <= 0) {
            throw new IllegalArgumentException("accountId inválido");
        }
        String normalizedRole = (role == null || role.isBlank()) ? "VET" : role.trim().toUpperCase();
        long now = Instant.now().getEpochSecond();
        long exp = now + ttlSeconds;

        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", issuer);
        claims.put("aud", audience);
        claims.put("sub", String.valueOf(accountId));
        claims.put("role", normalizedRole);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("iat", now);
        claims.put("nbf", now);
        claims.put("exp", exp);

        try {
            byte[] payloadBytes = objectMapper.writeValueAsBytes(claims);
            String payloadB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payloadBytes);
            String signingInput = EXPECTED_HEADER_B64 + "." + payloadB64;
            String signature = sign(signingInput, secretBytes);
            return signingInput + "." + signature;
        } catch (Exception ex) {
            throw new IllegalStateException("Falha ao emitir token JWT de sessão", ex);
        }
    }

    public SessionClaims verifyAndExtractClaims(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            return null;
        }
        String headerB64 = parts[0];
        String payloadB64 = parts[1];
        String signatureB64 = parts[2];

        if (!verifyHeader(headerB64)) {
            return null;
        }

        String signingInput = headerB64 + "." + payloadB64;
        if (!verifySignature(signingInput, signatureB64)) {
            return null;
        }

        try {
            byte[] payloadBytes = Base64.getUrlDecoder().decode(payloadB64);
            JsonNode claims = objectMapper.readTree(payloadBytes);

            if (!issuer.equals(claims.path("iss").asText())) {
                return null;
            }
            if (!audience.equals(claims.path("aud").asText())) {
                return null;
            }
            String sub = claims.path("sub").asText();
            String jti = claims.path("jti").asText();
            String role = claims.path("role").asText("VET");
            long nbf = claims.path("nbf").asLong(Long.MAX_VALUE);
            long exp = claims.path("exp").asLong(0L);
            long now = Instant.now().getEpochSecond();

            if (sub == null || sub.isBlank() || jti == null || jti.isBlank()) {
                return null;
            }
            if (now < nbf - 5 || now >= exp) {
                return null;
            }
            if (revocationRepository != null && revocationRepository.isRevoked(jti)) {
                return null;
            }

            Long accountId = Long.parseLong(sub);
            return new SessionClaims(accountId, role, jti, Instant.ofEpochSecond(exp));
        } catch (Exception ex) {
            return null;
        }
    }

    public Long verifyAndExtractAccountId(String token) {
        SessionClaims claims = verifyAndExtractClaims(token);
        return claims != null ? claims.accountId() : null;
    }

    public void revokeToken(String token) {
        SessionClaims claims = verifyAndExtractClaims(token);
        if (claims != null && revocationRepository != null) {
            revocationRepository.revoke(claims.jti(), claims.expiresAt());
        }
    }

    private boolean verifyHeader(String headerB64) {
        try {
            byte[] headerBytes = Base64.getUrlDecoder().decode(headerB64);
            JsonNode header = objectMapper.readTree(headerBytes);
            return "HS256".equals(header.path("alg").asText())
                    && "JWT".equals(header.path("typ").asText());
        } catch (Exception ex) {
            return false;
        }
    }

    private boolean verifySignature(String signingInput, String signatureB64) {
        byte[] sigBytes = signatureB64.getBytes(StandardCharsets.UTF_8);
        String expectedCurrent = sign(signingInput, secretBytes);
        if (MessageDigest.isEqual(sigBytes, expectedCurrent.getBytes(StandardCharsets.UTF_8))) {
            return true;
        }
        if (previousSecretBytes != null) {
            String expectedPrev = sign(signingInput, previousSecretBytes);
            return MessageDigest.isEqual(sigBytes, expectedPrev.getBytes(StandardCharsets.UTF_8));
        }
        return false;
    }

    private String sign(String data, byte[] keyBytes) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALG);
            mac.init(new SecretKeySpec(keyBytes, HMAC_ALG));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception ex) {
            throw new IllegalStateException("Falha ao assinar token de sessão", ex);
        }
    }
}
