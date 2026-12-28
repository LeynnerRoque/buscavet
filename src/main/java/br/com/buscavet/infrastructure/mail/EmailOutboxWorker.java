package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.domain.model.templates.EmailMessage;
import br.com.buscavet.domain.port.EmailSender;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import br.com.buscavet.infrastructure.persistence.jpa.repository.EmailOutboxRepository;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Instant;
import java.util.List;

@Slf4j
@ApplicationScoped
public class EmailOutboxWorker {

    @Inject
    EmailOutboxRepository outboxRepository;

    @Inject
    EmailSender emailSender;

    @ConfigProperty(name = "buscavet.mail.outbox.batch-size", defaultValue = "25")
    int batchSize;

    @ConfigProperty(name = "buscavet.mail.outbox.max-attempts", defaultValue = "5")
    int maxAttempts;

    @ConfigProperty(name = "buscavet.mail.outbox.backoff-base-seconds", defaultValue = "30")
    long backoffBaseSeconds;

    @Scheduled(every = "${buscavet.mail.outbox.poll-every:10s}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    @Transactional
    public void processPendingBatch() {
        Instant now = Instant.now();
        List<EmailOutboxEntity> batch = outboxRepository.findDueBatch(now, batchSize);
        for (EmailOutboxEntity item : batch) {
            item.status = EmailOutboxStatus.PROCESSING;
            item.attempts += 1;

            EmailMessage message = new EmailMessage(
                    item.idempotencyKey,
                    item.recipientEmail,
                    item.subject,
                    item.textBody,
                    item.htmlBody
            );

            try {
                emailSender.send(message);
                item.status = EmailOutboxStatus.SENT;
                item.sentAt = Instant.now();
                item.lastError = null;
            } catch (Exception ex) {
                log.warn("EMAIL_OUTBOX_SEND_FAILED outboxId={} idempotencyKey={} attempts={} errorType={}",
                        item.id, item.idempotencyKey, item.attempts, ex.getClass().getSimpleName());
                String err = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                item.lastError = err.length() > 2000 ? err.substring(0, 2000) : err;
                if (item.attempts >= maxAttempts) {
                    item.status = EmailOutboxStatus.FAILED;
                } else {
                    long delaySeconds = backoffBaseSeconds * (1L << Math.min(item.attempts - 1, 6));
                    item.status = EmailOutboxStatus.PENDING;
                    item.nextAttemptAt = Instant.now().plusSeconds(delaySeconds);
                }
            }
        }
    }
}
