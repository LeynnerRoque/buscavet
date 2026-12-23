package br.com.buscavet.infrastructure.persistence.jpa.entities;

import br.com.buscavet.domain.model.enums.EstablishmentType;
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
        name = "veterinary_establishments",
        indexes = {
                @Index(name = "idx_vet_est_lat_lng", columnList = "latitude, longitude"),
                @Index(name = "idx_vet_est_type", columnList = "type"),
                @Index(name = "idx_vet_est_open24h", columnList = "open_24_hours")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_vet_est_external_id", columnNames = "external_id")
        })
public class VeterinaryEstablishmentJpaEntity extends PanacheEntityBase {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "internal_id", length = 64)
    public String internalId;

    @Column(name = "osm_id")
    public Long osmId;

    @Column(name = "osm_type", length = 16)
    public String osmType;

    @Column(name = "external_id", length = 120)
    public String externalId;

    @Column(length = 20)
    public String cnpj;

    @Column(length = 220)
    public String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    public EstablishmentType type;

    @Column(length = 340)
    public String address;

    @Column(length = 160)
    public String neighborhood;

    @Column(length = 120)
    public String city;

    @Column(length = 60)
    public String state;

    @Column(length = 32)
    public String region;

    @Column(name = "postal_code", length = 16)
    public String postalCode;

    @Column(nullable = false)
    public double latitude;

    @Column(nullable = false)
    public double longitude;

    @Column(name = "geo_precision", length = 40)
    public String geoPrecision;

    @Column(length = 160)
    public String phone;

    @Column(length = 180)
    public String email;

    @Column(length = 160)
    public String whatsapp;

    @Column(length = 400)
    public String website;

    @Column(name = "opening_hours", length = 500)
    public String openingHours;

    @Column(name = "open_24_hours", nullable = false)
    public boolean open24Hours;

    @Column(name = "emergency_care", nullable = false)
    public boolean emergencyCare;

    @Column(name = "wild_animals_care", nullable = false)
    public boolean wildAnimalsCare;

    @Column(name = "exotic_animals_care", nullable = false)
    public boolean exoticAnimalsCare;

    @Column(name = "surgery_service", nullable = false)
    public boolean surgeryService;

    @Column(name = "hospitalization_service", nullable = false)
    public boolean hospitalizationService;

    @Column(length = 500)
    public String specialties;

    @Column(length = 500)
    public String services;

    @Column(length = 80)
    public String crmv;

    @Column(name = "data_source", nullable = false, length = 160)
    public String dataSource;

    @Column(name = "imported_at")
    public Instant importedAt;

    @Column(name = "last_updated", nullable = false)
    public Instant lastUpdated;

    @Column(name = "verification_status", length = 40)
    public String verificationStatus;

    public VeterinaryEstablishmentJpaEntity() {
    }
}
