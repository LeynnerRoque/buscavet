package br.com.buscavet.infrastructure.persistence.jpa.entities;

import br.com.buscavet.domain.model.enums.EmailOutboxStatus;
import br.com.buscavet.domain.model.enums.EmailTemplateType;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

@Entity
@Table(
        name = "email_outbox",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_email_outbox_idempotency", columnNames = "idempotency_key")
        },
        indexes = {
                @Index(name = "idx_email_outbox_pending", columnList = "status, next_attempt_at, id")
        }
)
public class EmailOutboxEntity extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "idempotency_key", nullable = false, length = 160)
    public String idempotencyKey;

    @Column(name = "recipient_email", nullable = false, length = 180)
    public String recipientEmail;

    @Enumerated(EnumType.STRING)
    @Column(name = "template_type", nullable = false, length = 40)
    public EmailTemplateType templateType;

    @Column(nullable = false, length = 220)
    public String subject;

    @Column(name = "text_body", nullable = false, columnDefinition = "TEXT")
    public String textBody;

    @Column(name = "html_body", columnDefinition = "TEXT")
    public String htmlBody;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    public EmailOutboxStatus status;

    @Column(nullable = false)
    public int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    public Instant nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "TEXT")
    public String lastError;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "sent_at")
    public Instant sentAt;

    @Column(name = "expires_at")
    public Instant expiresAt;
}
