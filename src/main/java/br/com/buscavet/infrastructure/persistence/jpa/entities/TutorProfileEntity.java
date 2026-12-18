package br.com.buscavet.infrastructure.persistence.jpa.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "tutor_profiles")
public class TutorProfileEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(name = "account_id", nullable = false, unique = true)
    public Long accountId;

    @Column(name = "full_name", nullable = false, length = 180)
    public String fullName;

    @Column(nullable = false, length = 180)
    public String email;

    @Column(length = 50)
    public String phone;

    @Column(length = 120)
    public String city;

    @Column(name = "photo_url", columnDefinition = "TEXT")
    public String photoUrl;

    @Column(name = "privacy_notice_accepted_at")
    public Instant privacyNoticeAcceptedAt;

    @Column(name = "marketing_consent", nullable = false)
    public boolean marketingConsent;

    @Column(name = "marketing_consent_updated_at")
    public Instant marketingConsentUpdatedAt;

    @Column(name = "created_at", nullable = false)
    public Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;
}
