package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.templates.EmailMessage;
import io.quarkus.runtime.configuration.ConfigUtils;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;
import java.util.List;
import java.util.Locale;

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

    private final String normalizedBaseUrl;

    @Inject
    public EmailTemplateRenderer(
            @ConfigProperty(name = "buscavet.app.base-url") String baseUrl) {
        this(baseUrl, isProductionProfile());
    }

    public EmailTemplateRenderer(String baseUrl, boolean productionMode) {
        this.normalizedBaseUrl = validateAndNormalizeBaseUrl(baseUrl, productionMode);
    }

    private static boolean isProductionProfile() {
        List<String> profiles = ConfigUtils.getProfiles();
        return profiles.contains("prod") || (!profiles.contains("dev") && !profiles.contains("test"));
    }

    /**
     * Validates that the configured public base URL is well-formed, free of credentials,
     * and strictly HTTPS in production (never derived from untrusted Host headers).
     */
    public static String validateAndNormalizeBaseUrl(String raw, boolean productionMode) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("BUSCAVET_APP_BASE_URL não configurada.");
        }
        String trimmed = raw.trim().replaceAll("/+$", "");
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("BUSCAVET_APP_BASE_URL inválida.", ex);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw new IllegalStateException("BUSCAVET_APP_BASE_URL deve utilizar esquema http ou https.");
        }
        if (productionMode && !"https".equals(scheme)) {
            throw new IllegalStateException("BUSCAVET_APP_BASE_URL deve utilizar HTTPS em produção.");
        }
        if (uri.getHost() == null || uri.getHost().isBlank() || uri.getUserInfo() != null) {
            throw new IllegalStateException("BUSCAVET_APP_BASE_URL deve possuir host válido e sem credenciais.");
        }
        return trimmed;
    }

    public String getNormalizedBaseUrl() {
        return normalizedBaseUrl;
    }

    public EmailMessage welcomeAccount(Long accountId, String email, String fullName) {
        String safeName = (fullName == null || fullName.isBlank()) ? "utilizador" : fullName.trim();
        String key = "WELCOME_ACCOUNT:" + accountId;
        String subject = "Bem-vindo ao BuscaVet";
        String textBody = """
                Olá, %s!

                A sua conta no BuscaVet foi criada com sucesso.
                Aceda à plataforma em: %s

                Equipa BuscaVet
                """.formatted(safeName, normalizedBaseUrl);

        String htmlBody = renderTemplate(
                subject,
                HERO_IMAGE_PATH,
                "Atendimento veterinário próximo no BuscaVet",
                "Boas-vindas",
                "Olá, " + safeName + "!",
                "A sua conta no BuscaVet foi criada com sucesso. Encontre clínicas e profissionais na sua região de forma simples.",
                "Abrir BuscaVet",
                normalizedBaseUrl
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
        String link = referenceRequestId != null
                ? normalizedBaseUrl + "/?requestId=" + referenceRequestId
                : normalizedBaseUrl;

        String subject = "BuscaVet — " + safeTitle;
        String textBody = """
                %s

                %s

                Ver detalhes: %s
                """.formatted(safeTitle, safeMessage, link);

        boolean isVetContext = safeTitle.toLowerCase(Locale.ROOT).contains("crmv")
                || safeTitle.toLowerCase(Locale.ROOT).contains("veterin")
                || safeMessage.toLowerCase(Locale.ROOT).contains("solicita");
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

    public EmailMessage passwordReset(
            Long resetTokenId,
            String email,
            String fullName,
            String rawToken,
            long ttlMinutes
    ) {
        String safeName = (fullName == null || fullName.isBlank()) ? "usuário" : fullName.trim();
        long validMinutes = Math.max(1L, ttlMinutes);
        String key = "PASSWORD_RESET:" + resetTokenId;
        String resetLink = normalizedBaseUrl + "/reset-password.html?token=" + rawToken;
        String subject = "BuscaVet — Redefinição de senha";

        String textBody = """
                Olá, %s!

                Recebemos uma solicitação para redefinir a senha da sua conta no BuscaVet.

                Para criar uma nova senha, acesse o link abaixo (válido por %d minutos e de uso único):
                %s

                Se você não solicitou esta redefinição, ignore este e-mail com segurança. Sua senha atual permanecerá inalterada.

                Equipe BuscaVet
                """.formatted(safeName, validMinutes, resetLink);

        String bodyParagraph = "Recebemos uma solicitação para redefinir a senha da sua conta no BuscaVet. "
                + "Use o botão abaixo para cadastrar uma nova senha. Este link é de uso único e expira em "
                + validMinutes + " minutos. "
                + "Caso você não tenha feito esta solicitação, basta ignorar esta mensagem — nenhuma alteração será realizada.";

        String htmlBody = renderTemplate(
                subject,
                HERO_IMAGE_PATH,
                "BuscaVet — Segurança da conta",
                "Segurança da conta",
                "Redefinição de senha",
                bodyParagraph,
                "Redefinir minha senha",
                resetLink
        );

        return new EmailMessage(key, email, subject, textBody, htmlBody);
    }

    public EmailMessage passwordChanged(
            Long accountId,
            Long resetTokenId,
            String email,
            String fullName
    ) {
        String safeName = (fullName == null || fullName.isBlank()) ? "usuário" : fullName.trim();
        String key = "PASSWORD_CHANGED:" + accountId + ":" + resetTokenId;
        String subject = "BuscaVet — Sua senha foi alterada";

        String textBody = """
                Olá, %s!

                Confirmamos que a senha da sua conta no BuscaVet foi redefinida com sucesso.
                Por segurança, todas as sessões anteriores foram encerradas. Faça login novamente utilizando sua nova senha.

                Se você não reconhece esta alteração, solicite imediatamente uma nova recuperação de senha em:
                %s

                Equipe BuscaVet
                """.formatted(safeName, normalizedBaseUrl);

        String bodyParagraph = "Confirmamos que a senha da sua conta no BuscaVet foi alterada com sucesso. "
                + "Por segurança, todas as sessões anteriores foram encerradas e será necessário entrar novamente com a nova senha. "
                + "Se você não reconhece esta ação, solicite imediatamente uma nova recuperação de senha.";

        String htmlBody = renderTemplate(
                subject,
                HERO_IMAGE_PATH,
                "BuscaVet — Confirmação de alteração de senha",
                "Segurança da conta",
                "Senha alterada com sucesso",
                bodyParagraph,
                "Acessar o BuscaVet",
                normalizedBaseUrl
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
        String imageUrl = normalizedBaseUrl + imagePath;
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
