package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "vet_accounts")
public class VetAccountEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(nullable = false, unique = true, length = 180)
    public String email;

    @Column(name = "full_name", nullable = false, length = 180)
    public String fullName;

    @Column(name = "password_hash", length = 255)
    public String passwordHash;

    @Column(nullable = false, length = 40)
    public String provider;

    @Column(name = "provider_subject", length = 255)
    public String providerSubject;

    @Column(name = "photo_url", columnDefinition = "TEXT")
    public String photoUrl;

    @Column(name = "roles", length = 120)
    public String roles;

    @Column(name = "privacy_notice_accepted_at")
    public Instant privacyNoticeAcceptedAt;

    @Column(name = "marketing_consent")
    public Boolean marketingConsent;

    @Column(name = "marketing_consent_updated_at")
    public Instant marketingConsentUpdatedAt;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "credentials_version", nullable = false, columnDefinition = "BIGINT NOT NULL DEFAULT 1")
    public long credentialsVersion = 1L;
}