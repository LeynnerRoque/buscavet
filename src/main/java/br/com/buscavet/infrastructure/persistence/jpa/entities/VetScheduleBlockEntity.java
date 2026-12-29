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
        name = "vet_schedule_blocks",
        indexes = {
                @Index(name = "idx_vsb_vet_profile_range", columnList = "vet_profile_id,start_at,end_at")
        }
)
public class VetScheduleBlockEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "vet_profile_id", nullable = false)
    public Long vetProfileId;

    @Column(name = "vet_account_id", nullable = false)
    public Long vetAccountId;

    @Column(name = "start_at", nullable = false)
    public Instant startAt;

    @Column(name = "end_at", nullable = false)
    public Instant endAt;

    @Column(name = "all_day", nullable = false)
    public boolean allDay;

    @Column(name = "reason", length = 240)
    public String reason;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;
}
