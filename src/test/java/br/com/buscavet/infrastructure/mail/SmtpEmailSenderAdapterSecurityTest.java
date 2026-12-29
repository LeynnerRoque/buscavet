package br.com.buscavet.infrastructure.mail;

import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Unit security tests for BV-AUD-016 (SMTP TLS hostname verification & PII-free recipient logging).
 */
class SmtpEmailSenderAdapterSecurityTest {

    @Test
    void enforcesStartTlsAndHostnameVerificationAndHashesRecipientForLogs() {
        SmtpEmailSenderAdapter adapter = new SmtpEmailSenderAdapter();
        adapter.host = "smtp.gmail.com";
        adapter.port = 587;

        Properties props = adapter.buildSmtpProperties();
        assertEquals("true", props.getProperty("mail.smtp.auth"));
        assertEquals("true", props.getProperty("mail.smtp.starttls.enable"));
        assertEquals("true", props.getProperty("mail.smtp.starttls.required"));
        assertEquals("true", props.getProperty("mail.smtp.ssl.checkserveridentity"));

        String email = "tutor.privado@example.com";
        String hashed = SmtpEmailSenderAdapter.hashRecipientForLog(email);
        assertEquals(12, hashed.length());
        assertFalse(hashed.contains("@"));
        assertFalse(hashed.contains("tutor"));
        assertEquals(hashed, SmtpEmailSenderAdapter.hashRecipientForLog("  TUTOR.PRIVADO@EXAMPLE.COM "));
        assertNotEquals(hashed, SmtpEmailSenderAdapter.hashRecipientForLog("outro@example.com"));
    }
}
