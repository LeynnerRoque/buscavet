package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.templates.EmailMessage;
import br.com.buscavet.domain.port.EmailSender;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Properties;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
@Slf4j
public class SmtpEmailSenderAdapter implements EmailSender {

    @ConfigProperty(name = "buscavet.mail.from", defaultValue = "no-reply@buscavet.com.br")
    String fromAddress;

    @ConfigProperty(name = "buscavet.mail.reply-to", defaultValue = "")
    String replyToAddress;

    @ConfigProperty(name = "quarkus.mailer.host", defaultValue = "smtp.gmail.com")
    String host;

    @ConfigProperty(name = "quarkus.mailer.port", defaultValue = "587")
    int port;

    @ConfigProperty(name = "quarkus.mailer.username", defaultValue = "")
    String username;

    @ConfigProperty(name = "quarkus.mailer.password", defaultValue = "")
    String password;

    @ConfigProperty(name = "buscavet.mail.smtp.connect-timeout-ms", defaultValue = "10000")
    int connectTimeoutMs = 10000;

    @ConfigProperty(name = "buscavet.mail.smtp.read-timeout-ms", defaultValue = "15000")
    int readTimeoutMs = 15000;

    @ConfigProperty(name = "buscavet.mail.smtp.write-timeout-ms", defaultValue = "15000")
    int writeTimeoutMs = 15000;

    @Override
    public void send(EmailMessage message) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalStateException("SMTP credentials are missing (quarkus.mailer.username/password)");
        }

        Properties props = buildSmtpProperties();

        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(username, password);
            }
        });

        try {
            MimeMessage mimeMessage = buildMimeMessage(session, message);

            log.info("MAIL_SEND_ATTEMPT idempotencyKey={} recipientHash={} host={} port={}",
                    message.idempotencyKey(), hashRecipientForLog(message.to()), host, port);
            Transport.send(mimeMessage);
        } catch (MessagingException e) {
            throw new IllegalStateException("Failed to send email (idempotencyKey=" + message.idempotencyKey() + ")", e);
        }
    }

    MimeMessage buildMimeMessage(Session session, EmailMessage message) throws MessagingException {
        MimeMessage mimeMessage = new MimeMessage(session);
        mimeMessage.setFrom(new InternetAddress(fromAddress));
        if (replyToAddress != null && !replyToAddress.isBlank()) {
            mimeMessage.setReplyTo(InternetAddress.parse(replyToAddress.trim(), false));
        }
        mimeMessage.setRecipients(Message.RecipientType.TO, InternetAddress.parse(message.to(), false));
        mimeMessage.setSubject(message.subject(), StandardCharsets.UTF_8.name());

        boolean hasHtml = message.htmlBody() != null && !message.htmlBody().isBlank();
        if (hasHtml) {
            MimeMultipart multipart = new MimeMultipart("alternative");

            MimeBodyPart textPart = new MimeBodyPart();
            textPart.setText(message.textBody() != null ? message.textBody() : "", StandardCharsets.UTF_8.name());
            multipart.addBodyPart(textPart);

            MimeBodyPart htmlPart = new MimeBodyPart();
            htmlPart.setContent(message.htmlBody(), "text/html; charset=UTF-8");
            multipart.addBodyPart(htmlPart);

            mimeMessage.setContent(multipart);
        } else {
            mimeMessage.setText(message.textBody() != null ? message.textBody() : "", StandardCharsets.UTF_8.name());
        }
        return mimeMessage;
    }

    Properties buildSmtpProperties() {
        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.starttls.enable", "true");
        props.put("mail.smtp.starttls.required", "true");
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtp.host", host);
        props.put("mail.smtp.port", String.valueOf(port));
        props.put("mail.smtp.connectiontimeout", String.valueOf(clampTimeout(connectTimeoutMs, 10000)));
        props.put("mail.smtp.timeout", String.valueOf(clampTimeout(readTimeoutMs, 15000)));
        props.put("mail.smtp.writetimeout", String.valueOf(clampTimeout(writeTimeoutMs, 15000)));
        return props;
    }

    private static int clampTimeout(int configured, int fallback) {
        if (configured <= 0) {
            return fallback;
        }
        return Math.max(1000, Math.min(60000, configured));
    }

    static String hashRecipientForLog(String email) {
        if (email == null || email.isBlank()) {
            return "empty";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(email.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 12);
        } catch (Exception ex) {
            return "hash_err";
        }
    }
}
