package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.templates.EmailMessage;
import br.com.buscavet.domain.port.EmailSender;
import io.quarkus.mailer.Mail;
import io.quarkus.mailer.Mailer;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

@ApplicationScoped
@Slf4j
public class SmtpEmailSenderAdapter implements EmailSender {

    @Inject
    Mailer mailer;

    @ConfigProperty(name = "buscavet.mail.from" ,defaultValue = "no-reply@buscavet.com.br")
    String fromAddress;

    @Override
    public void send(EmailMessage message) {
        Mail mail = Mail.withText(message.to(), message.subject(), message.textBody())
                .setFrom(fromAddress);
        if (message.htmlBody() != null && !message.htmlBody().isBlank()) {
            mail.setHtml(message.htmlBody());
        }
        log.info("Mail send to confirm");
        mailer.send(mail);
    }
}
