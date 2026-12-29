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
        name = "schedule_occurrences",
        indexes = {
                @Index(name = "idx_so_request", columnList = "service_request_id"),
                @Index(name = "idx_so_actor", columnList = "actor_account_id,occurred_at")
        }
)
public class ScheduleOccurrenceEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "service_request_id", nullable = false)
    public Long serviceRequestId;

    @Column(name = "actor_account_id")
    public Long actorAccountId;

    @Column(name = "actor_role", nullable = false, length = 30)
    public String actorRole;

    @Column(name = "occurrence_type", nullable = false, length = 50)
    public String occurrenceType;

    @Column(name = "reason", length = 400)
    public String reason;

    @Column(name = "hours_before_appointment")
    public Long hoursBeforeAppointment;

    @Column(name = "occurred_at", nullable = false)
    public Instant occurredAt;
}
