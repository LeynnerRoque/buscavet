package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(
        name = "user_notifications",
        indexes = {
                @Index(name = "idx_un_recipient_read", columnList = "recipient_account_id, is_read, created_at")
        }
)
public class UserNotificationEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "recipient_account_id", nullable = false)
    public Long recipientAccountId;

    @Column(name = "type", nullable = false, length = 40)
    public String type;

    @Column(name = "reference_request_id")
    public Long referenceRequestId;

    @Column(name = "title", nullable = false, length = 160)
    public String title;

    @Column(name = "message", nullable = false, length = 500)
    public String message;

    @Column(name = "is_read", nullable = false)
    public boolean read;

    @Column(name = "read_at")
    public Instant readAt;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;
}
