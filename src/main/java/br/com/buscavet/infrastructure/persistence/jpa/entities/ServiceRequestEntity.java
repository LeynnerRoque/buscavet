package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(
        name = "vet_service_requests",
        indexes = {
                @Index(name = "idx_vsr_vet_profile", columnList = "vet_profile_id"),
                @Index(name = "idx_vsr_tutor_account", columnList = "tutor_account_id"),
                @Index(name = "idx_vsr_status", columnList = "status"),
                @Index(name = "idx_vsr_scheduled_at", columnList = "scheduled_at"),
                @Index(name = "idx_vsr_status_decline_deadline", columnList = "status,decline_deadline")
        }
)
public class ServiceRequestEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "vet_profile_id", nullable = false)
    public Long vetProfileId;

    @Column(name = "vet_account_id")
    public Long vetAccountId;

    @Column(name = "tutor_account_id")
    public Long tutorAccountId;

    @Column(name = "pet_id")
    public Long petId;

    @Column(name = "tutor_name", nullable = false, length = 160)
    public String tutorName;

    @Column(name = "pet_name", nullable = false, length = 120)
    public String petName;

    @Column(name = "pet_species", nullable = false, length = 80)
    public String petSpecies;

    @Column(name = "specialty", length = 120)
    public String specialty;

    @Column(name = "service_type", nullable = false, length = 100)
    public String serviceType;

    @Column(name = "modality", length = 30)
    public String modality;

    @Column(name = "urgency", length = 30)
    public String urgency;

    @Column(name = "insurance_name", length = 120)
    public String insuranceName;

    @Column(name = "reason", length = 240)
    public String reason;

    @Column(length = 1000)
    public String notes;

    @Column(name = "service_region", length = 200)
    public String serviceRegion;

    @Column(name = "service_address", length = 320)
    public String serviceAddress;

    @Column(name = "service_access_notes", length = 400)
    public String serviceAccessNotes;

    @Column(name = "service_latitude")
    public Double serviceLatitude;

    @Column(name = "service_longitude")
    public Double serviceLongitude;

    @Column(name = "search_latitude")
    public Double searchLatitude;

    @Column(name = "search_longitude")
    public Double searchLongitude;

    @Column(name = "scheduled_at")
    public Instant scheduledAt;

    @Column(name = "duration_minutes")
    public Integer durationMinutes;

    @Column(name = "accepted_at")
    public Instant acceptedAt;

    @Column(name = "decline_deadline")
    public Instant declineDeadline;

    @Column(name = "confirmed_at")
    public Instant confirmedAt;

    @Column(name = "declined_at")
    public Instant declinedAt;

    @Column(name = "decline_reason", length = 400)
    public String declineReason;

    @Column(name = "started_at")
    public Instant startedAt;

    @Column(name = "completed_at")
    public Instant completedAt;

    @Column(name = "cancelled_at")
    public Instant cancelledAt;

    @Column(name = "expires_at")
    public Instant expiresAt;

    @Column(name = "rejection_reason", length = 400)
    public String rejectionReason;

    @Column(name = "cancellation_reason", length = 400)
    public String cancellationReason;

    @Column(name = "original_price", precision = 10, scale = 2)
    public BigDecimal originalPrice;

    @Column(name = "final_price", precision = 10, scale = 2)
    public BigDecimal finalPrice;

    @Column(name = "estimated_value")
    public Double estimatedValue;

    @Column(nullable = false, length = 30)
    public String status;

    @Column(name = "requested_at", nullable = false)
    public Instant requestedAt;

    @Version
    @Column(name = "version")
    public Long version = 0L;
}
