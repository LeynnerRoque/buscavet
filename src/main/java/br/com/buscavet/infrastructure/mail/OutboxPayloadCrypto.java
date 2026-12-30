package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.application.service.SessionTokenService;
import io.quarkus.runtime.configuration.ConfigUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * Authenticated encryption at rest (AES-256-GCM) for sensitive email_outbox payloads
 * (such as password reset links containing one-time tokens) while awaiting SMTP delivery.
 *
 * Security invariants:
 * - Active key is supplied exclusively via BUSCAVET_OUTBOX_ENCRYPTION_KEY and validated fail-fast
 *   in production (min 32 bytes, min 8 distinct chars, no placeholders).
 * - Optional read-only fallback key (BUSCAVET_OUTBOX_ENCRYPTION_KEY_PREVIOUS) enables
 *   zero-downtime key rotation while pending PASSWORD_RESET rows are in flight.
 * - Random 96-bit IV per encryption + 128-bit GCM auth tag bound to idempotencyKey as AAD.
 * - Never logs the key or plaintext content.
 */
@ApplicationScoped
public class OutboxPayloadCrypto {

    public static final String ENCRYPTED_PREFIX = "ENC:AES256GCM:";
    public static final String REDACTED_PLACEHOLDER = "[REDACTED_SENSITIVE_CONTENT]";

    private static final String CIPHER_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final SecretKeySpec keySpec;
    private final SecretKeySpec previousKeySpec;
    private final SecureRandom secureRandom = new SecureRandom();

    @Inject
    public OutboxPayloadCrypto(
            @ConfigProperty(name = "buscavet.mail.outbox.encryption-key") String rawKey,
            @ConfigProperty(name = "buscavet.mail.outbox.previous-encryption-key") Optional<String> rawPreviousKey) {
        this(rawKey, rawPreviousKey.orElse(null), isProductionProfile());
    }

    public OutboxPayloadCrypto(String rawKey, boolean productionMode) {
        this(rawKey, null, productionMode);
    }

    public OutboxPayloadCrypto(String rawKey, String rawPreviousKey, boolean productionMode) {
        byte[] validated = SessionTokenService.validateSecret(
                rawKey,
                productionMode,
                "BUSCAVET_OUTBOX_ENCRYPTION_KEY"
        );
        this.keySpec = new SecretKeySpec(sha256(validated), "AES");
        if (rawPreviousKey != null && !rawPreviousKey.isBlank()) {
            byte[] prevValidated = SessionTokenService.validateSecret(
                    rawPreviousKey,
                    productionMode,
                    "BUSCAVET_OUTBOX_ENCRYPTION_KEY_PREVIOUS"
            );
            this.previousKeySpec = new SecretKeySpec(sha256(prevValidated), "AES");
        } else {
            this.previousKeySpec = null;
        }
    }

    private static boolean isProductionProfile() {
        List<String> profiles = ConfigUtils.getProfiles();
        return profiles.contains("prod") || (!profiles.contains("dev") && !profiles.contains("test"));
    }

    public String encrypt(String plaintext, String aad) {
        if (plaintext == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            secureRandom.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
            if (aad != null && !aad.isBlank()) {
                cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            }
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return ENCRYPTED_PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (Exception ex) {
            throw new IllegalStateException("Falha ao criptografar conteúdo sensível da outbox", ex);
        }
    }

    public String decryptIfEncrypted(String stored, String aad) {
        if (stored == null || !isEncrypted(stored)) {
            return stored;
        }
        byte[] combined;
        try {
            combined = Base64.getDecoder().decode(stored.substring(ENCRYPTED_PREFIX.length()));
        } catch (IllegalArgumentException ex) {
            throw new OutboxPayloadDecryptionException("Payload criptografado da outbox corrompido", ex);
        }
        if (combined.length <= IV_LENGTH_BYTES) {
            throw new OutboxPayloadDecryptionException("Payload criptografado da outbox corrompido");
        }
        byte[] iv = new byte[IV_LENGTH_BYTES];
        byte[] ciphertext = new byte[combined.length - IV_LENGTH_BYTES];
        System.arraycopy(combined, 0, iv, 0, IV_LENGTH_BYTES);
        System.arraycopy(combined, IV_LENGTH_BYTES, ciphertext, 0, ciphertext.length);

        try {
            return decryptWithKey(keySpec, iv, ciphertext, aad);
        } catch (Exception primaryEx) {
            if (previousKeySpec != null) {
                try {
                    return decryptWithKey(previousKeySpec, iv, ciphertext, aad);
                } catch (Exception fallbackEx) {
                    throw new OutboxPayloadDecryptionException(
                            "Falha ao descriptografar conteúdo sensível da outbox com a chave ativa ou anterior",
                            fallbackEx
                    );
                }
            }
            throw new OutboxPayloadDecryptionException(
                    "Falha ao descriptografar conteúdo sensível da outbox",
                    primaryEx
            );
        }
    }

    private String decryptWithKey(SecretKeySpec key, byte[] iv, byte[] ciphertext, String aad) throws Exception {
        Cipher cipher = Cipher.getInstance(CIPHER_TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_LENGTH_BITS, iv));
        if (aad != null && !aad.isBlank()) {
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        }
        byte[] plaintext = cipher.doFinal(ciphertext);
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    public static boolean isEncrypted(String value) {
        return value != null && value.startsWith(ENCRYPTED_PREFIX);
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
