package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.templates.EmailMessage;
import jakarta.enterprise.context.ApplicationScoped;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
public class EmailTemplateRenderer {

    private static final String HERO_IMAGE_PATH = "/assets/images/home-hero-inclusive.png";
    private static final String TUTOR_IMAGE_PATH = "/assets/images/home-tutor-vet-care.png";
    private static final String VET_IMAGE_PATH = "/assets/images/home-vet-digital.png";

    private static final String BASE_HTML = """
            <!doctype html>
            <html lang="pt-BR">
            <head>
              <meta charset="UTF-8">
              <meta name="viewport" content="width=device-width, initial-scale=1.0">
              <title>{{TITLE}}</title>
            </head>
            <body style="margin:0;padding:0;background-color:#f4f7f5;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,Helvetica,Arial,sans-serif;color:#142621;">
              <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="background-color:#f4f7f5;padding:24px 12px;">
                <tr>
                  <td align="center">
                    <table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="max-width:600px;background-color:#ffffff;border-radius:16px;overflow:hidden;border:1px solid #e2ebe6;">
                      <tr>
                        <td style="padding:18px 28px;background-color:#0f5c47;color:#ffffff;font-size:12px;letter-spacing:0.12em;text-transform:uppercase;font-weight:700;">
                          BuscaVet Brasil
                        </td>
                      </tr>
                      <tr>
                        <td align="center" style="background-color:#f8fbf9;padding:20px 28px 10px;">
                          <img src="{{IMAGE_URL}}" alt="{{IMAGE_ALT}}" width="460" style="display:block;width:100%;max-width:460px;height:auto;border-radius:12px;border:0;">
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:16px 28px 28px;">
                          <p style="margin:0 0 8px;font-size:12px;letter-spacing:0.1em;text-transform:uppercase;color:#0f765a;font-weight:700;">{{EYEBROW}}</p>
                          <h1 style="margin:0 0 12px;font-size:24px;line-height:1.25;color:#102a23;font-weight:700;">{{HEADING}}</h1>
                          <p style="margin:0 0 20px;font-size:15px;line-height:1.6;color:#3b4f49;">{{BODY_PARAGRAPH}}</p>
                          <table role="presentation" cellspacing="0" cellpadding="0" border="0" style="margin:20px 0 8px;">
                            <tr>
                              <td align="center" bgcolor="#0f765a" style="border-radius:10px;">
                                <a href="{{CTA_URL}}" target="_blank" style="display:inline-block;padding:12px 22px;font-size:15px;font-weight:600;color:#ffffff;text-decoration:none;">{{CTA_LABEL}}</a>
                              </td>
                            </tr>
                          </table>
                          <p style="margin:16px 0 0;font-size:12px;line-height:1.5;color:#667872;">
                            Se o botão não abrir, acesse:<br>
                            <a href="{{CTA_URL}}" style="color:#0f765a;word-break:break-all;">{{CTA_URL}}</a>
                          </p>
                        </td>
                      </tr>
                      <tr>
                        <td style="padding:16px 28px;background-color:#f4f7f5;border-top:1px solid #e2ebe6;font-size:12px;line-height:1.5;color:#5c6f69;">
                          BuscaVet · Atendimento veterinário em todo o Brasil.<br>
                          Mensagem automática enviada pelo sistema de notificações.
                        </td>
                      </tr>
                    </table>
                  </td>
                </tr>
              </table>
            </body>
            </html>
            """;

    @ConfigProperty(name = "buscavet.app.base-url", defaultValue = "https://buscavet-vsb9.onrender.com")
    String baseUrl;

    public EmailMessage welcomeAccount(Long accountId, String email, String fullName) {
        String safeName = (fullName == null || fullName.isBlank()) ? "utilizador" : fullName.trim();
        String key = "WELCOME_ACCOUNT:" + accountId;
        String subject = "Bem-vindo ao BuscaVet";
        String normalizedBase = normalizeBaseUrl(baseUrl);
        String textBody = """
                Olá, %s!

                A sua conta no BuscaVet foi criada com sucesso.
                Aceda à plataforma em: %s

                Equipa BuscaVet
                """.formatted(safeName, normalizedBase);

        String htmlBody = renderTemplate(
                subject,
                HERO_IMAGE_PATH,
                "Atendimento veterinário próximo no BuscaVet",
                "Boas-vindas",
                "Olá, " + safeName + "!",
                "A sua conta no BuscaVet foi criada com sucesso. Encontre clínicas e profissionais na sua região de forma simples.",
                "Abrir BuscaVet",
                normalizedBase
        );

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
        String normalizedBase = normalizeBaseUrl(baseUrl);
        String link = referenceRequestId != null
                ? normalizedBase + "/?requestId=" + referenceRequestId
                : normalizedBase;

        String subject = "BuscaVet — " + safeTitle;
        String textBody = """
                %s

                %s

                Ver detalhes: %s
                """.formatted(safeTitle, safeMessage, link);

        boolean isVetContext = safeTitle.toLowerCase().contains("crmv")
                || safeTitle.toLowerCase().contains("veterin")
                || safeMessage.toLowerCase().contains("solicita");
        String imagePath = isVetContext ? VET_IMAGE_PATH : TUTOR_IMAGE_PATH;
        String imageAlt = isVetContext
                ? "Veterinário gerenciando solicitações no BuscaVet"
                : "Veterinária atendendo um pet no BuscaVet";

        String htmlBody = renderTemplate(
                subject,
                imagePath,
                imageAlt,
                "Atualização do atendimento",
                safeTitle,
                safeMessage,
                "Ver detalhes no BuscaVet",
                link
        );

        return new EmailMessage(key, email, subject, textBody, htmlBody);
    }

    private String renderTemplate(
            String title,
            String imagePath,
            String imageAlt,
            String eyebrow,
            String heading,
            String bodyParagraph,
            String ctaLabel,
            String ctaUrl
    ) {
        String imageUrl = normalizeBaseUrl(baseUrl) + imagePath;
        return BASE_HTML
                .replace("{{TITLE}}", escapeHtml(title))
                .replace("{{IMAGE_URL}}", escapeHtml(imageUrl))
                .replace("{{IMAGE_ALT}}", escapeHtml(imageAlt))
                .replace("{{EYEBROW}}", escapeHtml(eyebrow))
                .replace("{{HEADING}}", escapeHtml(heading))
                .replace("{{BODY_PARAGRAPH}}", escapeHtml(bodyParagraph))
                .replace("{{CTA_LABEL}}", escapeHtml(ctaLabel))
                .replace("{{CTA_URL}}", escapeHtml(ctaUrl));
    }

    private String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return "https://buscavet-vsb9.onrender.com";
        }
        return raw.trim().replaceAll("/+$", "");
    }

    private String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
