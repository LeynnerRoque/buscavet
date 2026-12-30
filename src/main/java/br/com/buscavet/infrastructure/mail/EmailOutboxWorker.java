package br.com.buscavet.infrastructure.mail;

import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.domain.model.enums.EmailTemplateType;
import br.com.buscavet.domain.model.templates.EmailMessage;
import br.com.buscavet.domain.port.EmailSender;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import br.com.buscavet.infrastructure.persistence.jpa.repository.EmailOutboxRepository;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Processes pending email_outbox rows with:
 * - Multi-instance safe claiming via PESSIMISTIC_WRITE + SKIP LOCKED.
 * - Network SMTP I/O executed outside DB transactions.
 * - Transparent AES-256-GCM decryption in memory for sensitive PASSWORD_RESET payloads.
 * - Permanent redaction of sensitive payloads immediately after SENT or terminal FAILED/EXPIRED.
 */
@Slf4j
@ApplicationScoped
public class EmailOutboxWorker {

    @Inject
    EmailOutboxRepository outboxRepository;

    @Inject
    EmailSender emailSender;

    @Inject
    OutboxPayloadCrypto payloadCrypto;

    @ConfigProperty(name = "buscavet.mail.outbox.batch-size", defaultValue = "25")
    int batchSize;

    @ConfigProperty(name = "buscavet.mail.outbox.max-attempts", defaultValue = "5")
    int maxAttempts;

    @ConfigProperty(name = "buscavet.mail.outbox.backoff-base-seconds", defaultValue = "30")
    long backoffBaseSeconds;

    @ConfigProperty(name = "buscavet.mail.outbox.processing-lease-seconds", defaultValue = "120")
    long processingLeaseSeconds;

    private volatile Clock clock = Clock.systemUTC();
    private volatile EmailSender senderOverride;

    public void setClock(Clock clock) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public void setSenderOverrideForTest(EmailSender sender) {
        this.senderOverride = sender;
    }

    @Scheduled(every = "${buscavet.mail.outbox.poll-every:10s}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    public void processPendingBatch() {
        Instant now = Instant.now(clock);
        List<ClaimedItem> claimed = claimBatch(now);
        if (claimed.isEmpty()) {
            return;
        }
        EmailSender activeSender = senderOverride != null ? senderOverride : emailSender;

        for (ClaimedItem item : claimed) {
            Instant sendStart = Instant.now(clock);
            if (item.expiresAt() != null && !sendStart.isBefore(item.expiresAt())) {
                finalizeExpired(item.id(), item.sensitive());
                continue;
            }

            try {
                String plainText = payloadCrypto.decryptIfEncrypted(item.textBody(), item.idempotencyKey());
                String plainHtml = payloadCrypto.decryptIfEncrypted(item.htmlBody(), item.idempotencyKey());
                EmailMessage message = new EmailMessage(
                        item.idempotencyKey(),
                        item.recipientEmail(),
                        item.subject(),
                        plainText,
                        plainHtml
                );
                activeSender.send(message);
                finalizeSent(item.id(), item.sensitive(), Instant.now(clock));
            } catch (OutboxPayloadDecryptionException ex) {
                log.error("EMAIL_OUTBOX_DECRYPT_FAILED outboxId={} idempotencyKey={} attempts={}",
                        item.id(), item.idempotencyKey(), item.attempts());
                finalizeTerminalFailure(
                        item.id(),
                        item.sensitive(),
                        "OutboxPayloadDecryptionException: unable to decrypt sensitive outbox payload"
                );
            } catch (Exception ex) {
                log.warn("EMAIL_OUTBOX_SEND_FAILED outboxId={} idempotencyKey={} attempts={} errorType={}",
                        item.id(), item.idempotencyKey(), item.attempts(), ex.getClass().getSimpleName());
                String sanitizedError = sanitizeErrorForPersistence(ex);
                finalizeFailure(item.id(), item.attempts(), item.expiresAt(), item.sensitive(), sanitizedError, Instant.now(clock));
            }
        }
    }

    private List<ClaimedItem> claimBatch(Instant now) {
        long leaseSeconds = Math.max(30L, processingLeaseSeconds);
        return QuarkusTransaction.requiringNew().call(() -> {
            List<EmailOutboxEntity> due = outboxRepository.findDueBatchForUpdateSkipLocked(now, batchSize);
            List<ClaimedItem> result = new ArrayList<>(due.size());
            for (EmailOutboxEntity entity : due) {
                boolean reclaimedFromProcessing = entity.status == EmailOutboxStatus.PROCESSING;
                boolean sensitive = entity.templateType == EmailTemplateType.PASSWORD_RESET
                        || OutboxPayloadCrypto.isEncrypted(entity.textBody)
                        || OutboxPayloadCrypto.isEncrypted(entity.htmlBody);

                if (entity.expiresAt != null && !now.isBefore(entity.expiresAt)) {
                    entity.status = EmailOutboxStatus.FAILED;
                    entity.lastError = "Expired before SMTP delivery";
                    if (sensitive) {
                        entity.textBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                        entity.htmlBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                    }
                    continue;
                }

                if (reclaimedFromProcessing && entity.attempts >= maxAttempts) {
                    entity.status = EmailOutboxStatus.FAILED;
                    entity.lastError = "Abandoned in PROCESSING after max attempts";
                    if (sensitive) {
                        entity.textBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                        entity.htmlBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                    }
                    log.warn("EMAIL_OUTBOX_LEASE_EXHAUSTED outboxId={} idempotencyKey={} attempts={}",
                            entity.id, entity.idempotencyKey, entity.attempts);
                    continue;
                }

                if (reclaimedFromProcessing) {
                    log.warn("EMAIL_OUTBOX_LEASE_RECLAIMED outboxId={} idempotencyKey={} previousAttempts={}",
                            entity.id, entity.idempotencyKey, entity.attempts);
                }

                entity.status = EmailOutboxStatus.PROCESSING;
                entity.attempts += 1;
                entity.nextAttemptAt = now.plusSeconds(leaseSeconds);
                result.add(new ClaimedItem(
                        entity.id,
                        entity.idempotencyKey,
                        entity.recipientEmail,
                        entity.subject,
                        entity.textBody,
                        entity.htmlBody,
                        entity.attempts,
                        entity.expiresAt,
                        sensitive
                ));
            }
            outboxRepository.flush();
            return result;
        });
    }

    private void finalizeTerminalFailure(Long outboxId, boolean redactSensitive, String sanitizedError) {
        QuarkusTransaction.requiringNew().run(() -> {
            EmailOutboxEntity entity = outboxRepository.findById(outboxId);
            if (entity == null) {
                return;
            }
            entity.status = EmailOutboxStatus.FAILED;
            entity.lastError = sanitizedError;
            if (redactSensitive) {
                entity.textBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                entity.htmlBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
            }
        });
    }

    static String sanitizeErrorForPersistence(Exception ex) {
        String type = ex == null ? "UnknownException" : ex.getClass().getSimpleName();
        String raw = ex != null ? ex.getMessage() : null;
        if (raw == null || raw.isBlank()) {
            return type;
        }
        String singleLine = raw.replace('\r', ' ').replace('\n', ' ').trim();
        // Never persist URLs, query tokens, or encrypted blobs in last_error
        if (singleLine.contains("token=") || singleLine.contains("http://") || singleLine.contains("https://")
                || singleLine.contains(OutboxPayloadCrypto.ENCRYPTED_PREFIX)) {
            return type + ": sanitized delivery error";
        }
        String combined = type + ": " + singleLine;
        return combined.length() > 250 ? combined.substring(0, 250) : combined;
    }

    private void finalizeSent(Long outboxId, boolean redactSensitive, Instant sentAt) {
        QuarkusTransaction.requiringNew().run(() -> {
            EmailOutboxEntity entity = outboxRepository.findById(outboxId);
            if (entity == null) {
                return;
            }
            entity.status = EmailOutboxStatus.SENT;
            entity.sentAt = sentAt;
            entity.lastError = null;
            if (redactSensitive) {
                entity.textBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                entity.htmlBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
            }
        });
    }

    private void finalizeExpired(Long outboxId, boolean redactSensitive) {
        QuarkusTransaction.requiringNew().run(() -> {
            EmailOutboxEntity entity = outboxRepository.findById(outboxId);
            if (entity == null) {
                return;
            }
            entity.status = EmailOutboxStatus.FAILED;
            entity.lastError = "Expired before SMTP delivery";
            if (redactSensitive) {
                entity.textBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                entity.htmlBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
            }
        });
    }

    private void finalizeFailure(
            Long outboxId,
            int attempts,
            Instant expiresAt,
            boolean redactSensitive,
            String errorMessage,
            Instant now
    ) {
        QuarkusTransaction.requiringNew().run(() -> {
            EmailOutboxEntity entity = outboxRepository.findById(outboxId);
            if (entity == null) {
                return;
            }
            entity.lastError = errorMessage;
            long delaySeconds = backoffBaseSeconds * (1L << Math.min(Math.max(0, attempts - 1), 6));
            Instant nextAttempt = now.plusSeconds(delaySeconds);
            boolean expiredBeforeRetry = expiresAt != null && !nextAttempt.isBefore(expiresAt);

            if (attempts >= maxAttempts || expiredBeforeRetry) {
                entity.status = EmailOutboxStatus.FAILED;
                if (redactSensitive) {
                    entity.textBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                    entity.htmlBody = OutboxPayloadCrypto.REDACTED_PLACEHOLDER;
                }
            } else {
                entity.status = EmailOutboxStatus.PENDING;
                entity.nextAttemptAt = nextAttempt;
            }
        });
    }

    private record ClaimedItem(
            Long id,
            String idempotencyKey,
            String recipientEmail,
            String subject,
            String textBody,
            String htmlBody,
            int attempts,
            Instant expiresAt,
            boolean sensitive
    ) {}
}
