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
        name = "service_travel_sessions",
        indexes = {
                @Index(name = "idx_sts_request_id", columnList = "request_id", unique = true)
        }
)
public class ServiceTravelSessionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "request_id", nullable = false, unique = true)
    public Long requestId;

    @Column(name = "vet_profile_id", nullable = false)
    public Long vetProfileId;

    @Column(name = "vet_account_id", nullable = false)
    public Long vetAccountId;

    @Column(name = "status", nullable = false, length = 30)
    public String status;

    @Column(name = "sharing_active", nullable = false)
    public boolean sharingActive;

    @Column(name = "origin_lat")
    public Double originLat;

    @Column(name = "origin_lng")
    public Double originLng;

    @Column(name = "destination_lat")
    public Double destinationLat;

    @Column(name = "destination_lng")
    public Double destinationLng;

    @Column(name = "current_lat")
    public Double currentLat;

    @Column(name = "current_lng")
    public Double currentLng;

    @Column(name = "estimated_distance_km")
    public Double estimatedDistanceKm;

    @Column(name = "estimated_duration_minutes")
    public Integer estimatedDurationMinutes;

    @Column(name = "eta_at")
    public Instant etaAt;

    @Column(name = "estimation_method", length = 60)
    public String estimationMethod;

    @Column(name = "approximate", nullable = false)
    public boolean approximate = true;

    @Column(name = "started_at")
    public Instant startedAt;

    @Column(name = "arrived_at")
    public Instant arrivedAt;

    @Column(name = "last_updated_at")
    public Instant lastUpdatedAt;

    @Column(name = "ended_at")
    public Instant endedAt;
}
