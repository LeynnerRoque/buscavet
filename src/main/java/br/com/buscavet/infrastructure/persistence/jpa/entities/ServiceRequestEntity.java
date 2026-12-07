package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "vet_service_requests")
public class ServiceRequestEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "vet_profile_id", nullable = false)
    public Long vetProfileId;

    @Column(name = "tutor_name", nullable = false, length = 160)
    public String tutorName;

    @Column(name = "pet_name", nullable = false, length = 120)
    public String petName;

    @Column(name = "pet_species", nullable = false, length = 80)
    public String petSpecies;

    @Column(name = "service_type", nullable = false, length = 100)
    public String serviceType;

    @Column(name = "insurance_name", length = 120)
    public String insuranceName;

    @Column(length = 600)
    public String notes;

    @Column(nullable = false, length = 30)
    public String status;

    @Column(name = "requested_at", nullable = false)
    public Instant requestedAt;
}