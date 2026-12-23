package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.AccountRole;

import java.time.Instant;
import java.util.Set;

public record VetAccount(
        Long id,
        String email,
        String fullName,
        String passwordHash,
        String provider,
        String providerSubject,
        String photoUrl,
        Set<AccountRole> roles,
        Instant privacyNoticeAcceptedAt,
        boolean marketingConsent,
        Instant marketingConsentUpdatedAt,
        Instant createdAt
) {
    public boolean hasRole(AccountRole role) {
        return roles != null && roles.contains(role);
    }

    public AccountRole primaryRole() {
        if (roles != null && roles.contains(AccountRole.TUTOR) && !roles.contains(AccountRole.VETERINARIAN)) {
            return AccountRole.TUTOR;
        }
        return AccountRole.VETERINARIAN;
    }
}
