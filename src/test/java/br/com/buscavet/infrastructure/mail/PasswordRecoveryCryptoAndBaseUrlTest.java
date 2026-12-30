package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.templates.EmailMessage;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit security tests for OutboxPayloadCrypto (AES-256-GCM at-rest protection & key rotation),
 * EmailTemplateRenderer base URL hardening, SmtpEmailSenderAdapter config, and error sanitization.
 */
class PasswordRecoveryCryptoAndBaseUrlTest {

    private static String randomStrongKey() {
        byte[] bytes = new byte[48];
        new SecureRandom().nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Test
    void outboxCryptoEnforcesStrongKeysWithAccurateEnvVarNameAndAuthenticatesPayloadWithAad() {
        IllegalStateException emptyEx = assertThrows(IllegalStateException.class, () -> new OutboxPayloadCrypto("", true));
        assertTrue(emptyEx.getMessage().contains("BUSCAVET_OUTBOX_ENCRYPTION_KEY"));
        assertFalse(emptyEx.getMessage().contains("BUSCAVET_JWT_SECRET"));

        String shortSecret = "short-key-never-log";
        IllegalStateException shortEx = assertThrows(IllegalStateException.class, () -> new OutboxPayloadCrypto(shortSecret, true));
        assertTrue(shortEx.getMessage().contains("BUSCAVET_OUTBOX_ENCRYPTION_KEY"));
        assertFalse(shortEx.getMessage().contains(shortSecret));

        IllegalStateException placeholderEx = assertThrows(
                IllegalStateException.class,
                () -> new OutboxPayloadCrypto("local-dev-only-buscavet-outbox-aes-key-2026", true)
        );
        assertTrue(placeholderEx.getMessage().contains("BUSCAVET_OUTBOX_ENCRYPTION_KEY"));

        String strongKey = randomStrongKey();
        OutboxPayloadCrypto crypto = new OutboxPayloadCrypto(strongKey, true);

        String dummyToken = randomStrongKey();
        String secretLink = "https://buscavet.com.br/reset-password.html?token=" + dummyToken;
        String aad = "PASSWORD_RESET:42";

        String enc1 = crypto.encrypt(secretLink, aad);
        String enc2 = crypto.encrypt(secretLink, aad);

        assertTrue(OutboxPayloadCrypto.isEncrypted(enc1));
        assertFalse(enc1.contains(dummyToken));
        assertNotEquals(enc1, enc2, "Random IV must produce unique ciphertexts");
        assertEquals(secretLink, crypto.decryptIfEncrypted(enc1, aad));
        assertEquals(secretLink, crypto.decryptIfEncrypted(enc2, aad));

        // Mismatched AAD or tampered ciphertext must throw dedicated terminal OutboxPayloadDecryptionException
        assertThrows(OutboxPayloadDecryptionException.class, () -> crypto.decryptIfEncrypted(enc1, "PASSWORD_RESET:99"));
        String tampered = enc1.substring(0, enc1.length() - 2) + "AA";
        assertThrows(OutboxPayloadDecryptionException.class, () -> crypto.decryptIfEncrypted(tampered, aad));

        // Plaintext payloads pass through untouched
        assertEquals("plain-body", crypto.decryptIfEncrypted("plain-body", aad));
    }

    @Test
    void outboxCryptoSupportsZeroDowntimeKeyRotationViaPreviousKey() {
        String oldKey = randomStrongKey();
        String newKey = randomStrongKey();
        String aad = "PASSWORD_RESET:77";
        String payload = "https://buscavet.com.br/reset-password.html?token=RotationToken1234567890";

        OutboxPayloadCrypto oldCrypto = new OutboxPayloadCrypto(oldKey, true);
        String encryptedWithOld = oldCrypto.encrypt(payload, aad);

        // During rotation: newKey active, oldKey in previous-encryption-key
        OutboxPayloadCrypto rotatedCrypto = new OutboxPayloadCrypto(newKey, oldKey, true);
        assertEquals(payload, rotatedCrypto.decryptIfEncrypted(encryptedWithOld, aad));

        // Newly encrypted payloads use newKey (cannot be decrypted by oldCrypto alone)
        String encryptedWithNew = rotatedCrypto.encrypt(payload, aad);
        assertEquals(payload, rotatedCrypto.decryptIfEncrypted(encryptedWithNew, aad));
        assertThrows(OutboxPayloadDecryptionException.class, () -> oldCrypto.decryptIfEncrypted(encryptedWithNew, aad));

        // Weak previous key in production must fail fast referencing BUSCAVET_OUTBOX_ENCRYPTION_KEY_PREVIOUS
        IllegalStateException prevEx = assertThrows(
                IllegalStateException.class,
                () -> new OutboxPayloadCrypto(newKey, "short-prev", true)
        );
        assertTrue(prevEx.getMessage().contains("BUSCAVET_OUTBOX_ENCRYPTION_KEY_PREVIOUS"));
    }

    @Test
    void smtpAdapterHonorsConfiguredTimeoutsReplyToAndEnforcesStartTls() throws Exception {
        SmtpEmailSenderAdapter adapter = new SmtpEmailSenderAdapter();
        adapter.fromAddress = "no-reply@buscavet.com.br";
        adapter.replyToAddress = "suporte@buscavet.com.br";
        adapter.host = "smtp.example.test";
        adapter.port = 587;
        adapter.connectTimeoutMs = 7500;
        adapter.readTimeoutMs = 12000;
        adapter.writeTimeoutMs = 14000;

        Properties props = adapter.buildSmtpProperties();
        assertEquals("true", props.getProperty("mail.smtp.starttls.enable"));
        assertEquals("true", props.getProperty("mail.smtp.starttls.required"));
        assertEquals("true", props.getProperty("mail.smtp.ssl.checkserveridentity"));
        assertEquals("7500", props.getProperty("mail.smtp.connectiontimeout"));
        assertEquals("12000", props.getProperty("mail.smtp.timeout"));
        assertEquals("14000", props.getProperty("mail.smtp.writetimeout"));

        MimeMessage mime = adapter.buildMimeMessage(
                Session.getInstance(props),
                new EmailMessage("KEY:1", "user@example.test", "Assunto", "Texto", "<p>HTML</p>")
        );
        assertEquals("no-reply@buscavet.com.br", mime.getFrom()[0].toString());
        assertEquals("suporte@buscavet.com.br", mime.getReplyTo()[0].toString());
    }

    @Test
    void outboxWorkerSanitizesSensitiveErrorsBeforePersistence() {
        String leaked = EmailOutboxWorker.sanitizeErrorForPersistence(
                new IllegalStateException("SMTP fail https://buscavet.com.br/reset-password.html?token=SECRET123")
        );
        assertFalse(leaked.contains("SECRET123"));
        assertFalse(leaked.contains("token="));

        String normal = EmailOutboxWorker.sanitizeErrorForPersistence(
                new IllegalStateException("Connection timed out")
        );
        assertEquals("IllegalStateException: Connection timed out", normal);
    }

    @Test
    void baseUrlValidationRequiresHttpsInProductionAndAllowsLocalhostInDev() {
        assertEquals("https://buscavet.com.br",
                EmailTemplateRenderer.validateAndNormalizeBaseUrl("https://buscavet.com.br///", true));
        assertEquals("http://localhost:8080",
                EmailTemplateRenderer.validateAndNormalizeBaseUrl("http://localhost:8080/", false));

        assertThrows(IllegalStateException.class,
                () -> EmailTemplateRenderer.validateAndNormalizeBaseUrl("http://buscavet.com.br", true));
        assertThrows(IllegalStateException.class,
                () -> EmailTemplateRenderer.validateAndNormalizeBaseUrl("", true));
        assertThrows(IllegalStateException.class,
                () -> EmailTemplateRenderer.validateAndNormalizeBaseUrl("javascript:alert(1)", false));
        assertThrows(IllegalStateException.class,
                () -> EmailTemplateRenderer.validateAndNormalizeBaseUrl("https://user:pass@buscavet.com.br", true));
    }
}
