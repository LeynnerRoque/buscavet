package br.com.buscavet.application.service;

import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;

@ApplicationScoped
public class SessionTokenService {
    private static final String HMAC_ALG = "HmacSHA256";

    private final byte[] secretBytes;
    private final long ttlSeconds;

    public SessionTokenService(
            @ConfigProperty(name = "buscavet.auth.jwt-secret") String secret,
            @ConfigProperty(name = "buscavet.auth.token-ttl-seconds", defaultValue = "86400") long ttlSeconds) {
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
    }

    public String issueToken(Long accountId, String email) {
        long expiresAt = Instant.now().getEpochSecond() + ttlSeconds;
        String payload = accountId + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(email.getBytes(StandardCharsets.UTF_8)) + ":" + expiresAt;
        String payloadB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String signature = sign(payloadB64);
        return payloadB64 + "." + signature;
    }

    public Long verifyAndExtractAccountId(String token) {
        if (token == null || token.isBlank() || !token.contains(".")) {
            return null;
        }
        String[] parts = token.split("\\.", 2);
        String payloadB64 = parts[0];
        String signature = parts[1];
        String expectedSignature = sign(payloadB64);
        if (!MessageDigest.isEqual(signature.getBytes(StandardCharsets.UTF_8), expectedSignature.getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(payloadB64), StandardCharsets.UTF_8);
            String[] fields = decoded.split(":");
            if (fields.length != 3) {
                return null;
            }
            Long accountId = Long.parseLong(fields[0]);
            long expiresAt = Long.parseLong(fields[2]);
            if (Instant.now().getEpochSecond() > expiresAt) {
                return null;
            }
            return accountId;
        } catch (Exception ex) {
            return null;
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
}