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
        name = "service_chat_messages",
        indexes = {
                @Index(name = "idx_scm_request_created", columnList = "request_id, created_at")
        }
)
public class ServiceChatMessageEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "request_id", nullable = false)
    public Long requestId;

    @Column(name = "sender_account_id", nullable = false)
    public Long senderAccountId;

    @Column(name = "sender_role", nullable = false, length = 30)
    public String senderRole;

    @Column(name = "sender_name", nullable = false, length = 160)
    public String senderName;

    @Column(name = "content", nullable = false, length = 1000)
    public String content;

    @Column(name = "read_by_recipient", nullable = false)
    public boolean readByRecipient;

    @Column(name = "read_at")
    public Instant readAt;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;
}
