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
        name = "service_request_events",
        indexes = {
                @Index(name = "idx_sre_request_id", columnList = "request_id")
        }
)
public class ServiceRequestEventEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "request_id", nullable = false)
    public Long requestId;

    @Column(name = "previous_status", length = 30)
    public String previousStatus;

    @Column(name = "new_status", nullable = false, length = 30)
    public String newStatus;

    @Column(name = "actor_account_id")
    public Long actorAccountId;

    @Column(name = "actor_role", nullable = false, length = 30)
    public String actorRole;

    @Column(name = "actor_name", length = 160)
    public String actorName;

    @Column(name = "note", length = 500)
    public String note;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;
}
