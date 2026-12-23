package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.templates.EmailMessage;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class EmailTemplateRenderer {

    @ConfigProperty(name = "buscavet.app.base-url", defaultValue = "http://localhost:8080")
    String baseUrl;

    public EmailMessage welcomeAccount(Long accountId, String email, String fullName) {
        String safeName = (fullName == null || fullName.isBlank()) ? "utilizador" : fullName.trim();
        String key = "WELCOME_ACCOUNT:" + accountId;
        String subject = "Bem-vindo ao BuscaVet";
        String textBody = """
                Olá, %s!

                A sua conta no BuscaVet foi criada com sucesso.
                Aceda à plataforma em: %s

                Equipa BuscaVet
                """.formatted(safeName, baseUrl);

        String htmlBody = """
                <p>Olá, <strong>%s</strong>!</p>
                <p>A sua conta no <strong>BuscaVet</strong> foi criada com sucesso.</p>
                <p><a href="%s">Abrir BuscaVet</a></p>
                """.formatted(escapeHtml(safeName), escapeHtml(baseUrl));

        return new EmailMessage(key, email, subject, textBody, htmlBody);
    }

    public EmailMessage systemNotification(
            Long notificationId,
            String email,
            String title,
            String message,
            Long referenceRequestId
    ) {
        String key = "NOTIFICATION:" + notificationId;
        String safeTitle = (title == null || title.isBlank()) ? "Notificação BuscaVet" : title.trim();
        String safeMessage = message == null ? "" : message.trim();
        String link = referenceRequestId != null
                ? baseUrl + "/?requestId=" + referenceRequestId
                : baseUrl;

        String subject = "BuscaVet — " + safeTitle;
        String textBody = """
                %s

                %s

                Ver detalhes: %s
                """.formatted(safeTitle, safeMessage, link);

        String htmlBody = """
                <h3>%s</h3>
                <p>%s</p>
                <p><a href="%s">Ver detalhes no BuscaVet</a></p>
                """.formatted(escapeHtml(safeTitle), escapeHtml(safeMessage), escapeHtml(link));

        return new EmailMessage(key, email, subject, textBody, htmlBody);
    }

    private String escapeHtml(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
