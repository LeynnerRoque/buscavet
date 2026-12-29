package br.com.buscavet.application.service;

import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.domain.model.enums.EmailTemplateType;
import br.com.buscavet.domain.model.enums.NotificationType;
import br.com.buscavet.domain.model.templates.EmailMessage;
import br.com.buscavet.infrastructure.mail.EmailTemplateRenderer;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VetAccountEntity;
import br.com.buscavet.infrastructure.persistence.jpa.repository.EmailOutboxRepository;
import br.com.buscavet.infrastructure.persistence.jpa.repository.JpaVetRepositories;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

@ApplicationScoped
public class EmailOutboxService {

    private static final Set<NotificationType> EMAIL_ELIGIBLE_TYPES = EnumSet.of(
            NotificationType.NEW_REQUEST,
            NotificationType.SCHEDULE_REQUESTED,
            NotificationType.REQUEST_ACCEPTED,
            NotificationType.REQUEST_SCHEDULED,
            NotificationType.SCHEDULE_CONFIRMED,
            NotificationType.SCHEDULE_DECLINED_BY_VET,
            NotificationType.SCHEDULE_EXPIRED,
            NotificationType.REQUEST_REJECTED,
            NotificationType.REQUEST_CANCELLED,
            NotificationType.SERVICE_COMPLETED,
            NotificationType.REVIEW_PENDING,
            NotificationType.PRICE_ADJUSTMENT_REQUESTED,
            NotificationType.PRICE_ADJUSTMENT_APPROVED,
            NotificationType.PRICE_ADJUSTMENT_REJECTED
    );

    private final EmailOutboxRepository outboxRepository;
    private final EmailTemplateRenderer templateRenderer;
    private final JpaVetRepositories.AccountPanacheRepo accountRepo;

    @Inject
    public EmailOutboxService(
            EmailOutboxRepository outboxRepository,
            EmailTemplateRenderer templateRenderer,
            JpaVetRepositories.AccountPanacheRepo accountRepo) {
        this.outboxRepository = outboxRepository;
        this.templateRenderer = templateRenderer;
        this.accountRepo = accountRepo;
    }

    @Transactional
    public void enqueueWelcomeEmail(Long accountId, String email, String fullName) {
        if (accountId == null || email == null || email.isBlank()) {
            return;
        }
        EmailMessage msg = templateRenderer.welcomeAccount(accountId, email.trim(), fullName);
        enqueue(msg, EmailTemplateType.ACCOUNT_WELCOME);
    }

    @Transactional
    public void enqueueNotificationEmailIfEligible(
            Long notificationId,
            Long recipientAccountId,
            NotificationType type,
            Long referenceRequestId,
            String title,
            String message
    ) {
        if (notificationId == null || recipientAccountId == null || type == null) {
            return;
        }
        if (!EMAIL_ELIGIBLE_TYPES.contains(type)) {
            return;
        }
        VetAccountEntity account = accountRepo.findById(recipientAccountId);
        if (account == null || account.email == null || account.email.isBlank()) {
            return;
        }
        EmailMessage msg = templateRenderer.systemNotification(
                notificationId,
                account.email.trim(),
                title,
                message,
                referenceRequestId
        );

        enqueue(msg, EmailTemplateType.SYSTEM_NOTIFICATION);
    }

    private void enqueue(EmailMessage msg, EmailTemplateType templateType) {
        if (outboxRepository.existsByIdempotencyKey(msg.idempotencyKey())) {
            return;
        }
        Instant now = Instant.now();
        EmailOutboxEntity row = new EmailOutboxEntity();
        row.idempotencyKey = msg.idempotencyKey();
        row.recipientEmail = msg.to();
        row.templateType = templateType;
        row.subject = msg.subject();
        row.textBody = msg.textBody();
        row.htmlBody = msg.htmlBody();
        row.status = EmailOutboxStatus.PENDING;
        row.attempts = 0;
        row.nextAttemptAt = now;
        row.createdAt = now;
        outboxRepository.persist(row);
    }
}
