package br.com.buscavet.domain.service;

import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.domain.model.enums.EmailTemplateType;
import br.com.buscavet.domain.model.templates.EmailMessage;
import br.com.buscavet.infrastructure.mail.EmailTemplateRenderer;
import br.com.buscavet.infrastructure.persistence.jpa.entities.EmailOutboxEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.UserNotificationEntity;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VetAccountEntity;
import br.com.buscavet.infrastructure.persistence.jpa.repository.EmailOutboxRepository;
import br.com.buscavet.infrastructure.persistence.jpa.repository.JpaVetRepositories;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.List;

@ApplicationScoped
public class NotificationAndEmailService {

    @Inject
    EmailOutboxRepository outboxRepository;

    @Inject
    EmailTemplateRenderer templateRenderer;

    @Inject
    JpaVetRepositories.AccountPanacheRepo accountRepo;

    @Inject
    EntityManager entityManager;

    @Transactional
    public void enqueueWelcomeEmail(Long accountId, String email, String fullName) {
        if (accountId == null || email == null || email.isBlank()) {
            return;
        }
        EmailMessage msg = templateRenderer.welcomeAccount(accountId, email.trim(), fullName);
        enqueue(msg, EmailTemplateType.ACCOUNT_WELCOME);
    }

    @Transactional
    public UserNotificationEntity createNotificationAndEmail(
            Long recipientAccountId,
            String type,
            Long referenceRequestId,
            String title,
            String message,
            boolean sendEmail
    ) {
        Instant now = Instant.now();
        UserNotificationEntity entity = new UserNotificationEntity();
        entity.recipientAccountId = recipientAccountId;
        entity.type = type;
        entity.referenceRequestId = referenceRequestId;
        entity.title = title;
        entity.message = message;
        entity.read = false;
        entity.readAt = null;
        entity.createdAt = now;

        entityManager.persist(entity);
        entityManager.flush();

        if (sendEmail) {
            VetAccountEntity account = accountRepo.findById(recipientAccountId);
            if (account != null && account.email != null && !account.email.isBlank()) {
                EmailMessage msg = templateRenderer.systemNotification(
                        entity.id,
                        account.email.trim(),
                        title,
                        message,
                        referenceRequestId
                );
                enqueue(msg, EmailTemplateType.SYSTEM_NOTIFICATION);
            }
        }
        return entity;
    }

    public List<UserNotificationEntity> listByRecipient(Long recipientAccountId, int limit) {
        return entityManager.createQuery(
                        "SELECT n FROM UserNotificationEntity n "
                                + "WHERE n.recipientAccountId = :recipientId "
                                + "ORDER BY n.createdAt DESC, n.id DESC",
                        UserNotificationEntity.class
                )
                .setParameter("recipientId", recipientAccountId)
                .setMaxResults(Math.max(1, limit))
                .getResultList();
    }

    @Transactional
    public void markAsRead(Long notificationId, Long recipientAccountId) {
        UserNotificationEntity entity = entityManager.find(UserNotificationEntity.class, notificationId);
        if (entity != null && entity.recipientAccountId.equals(recipientAccountId) && !entity.read) {
            entity.read = true;
            entity.readAt = Instant.now();
        }
    }

    @Transactional
    public int markAllAsRead(Long recipientAccountId) {
        return entityManager.createQuery(
                        "UPDATE UserNotificationEntity n "
                                + "SET n.read = true, n.readAt = :now "
                                + "WHERE n.recipientAccountId = :recipientId AND n.read = false"
                )
                .setParameter("now", Instant.now())
                .setParameter("recipientId", recipientAccountId)
                .executeUpdate();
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
