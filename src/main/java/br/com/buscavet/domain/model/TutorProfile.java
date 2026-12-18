package br.com.buscavet.domain.model;

import java.time.Instant;

public record TutorProfile(
        Long id,
        Long accountId,
        String fullName,
        String email,
        String phone,
        String city,
        String photoUrl,
        Instant privacyNoticeAcceptedAt,
        boolean marketingConsent,
        Instant marketingConsentUpdatedAt,
        Instant createdAt,
        Instant updatedAt
) {}
