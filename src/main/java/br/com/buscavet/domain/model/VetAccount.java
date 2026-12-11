package br.com.buscavet.domain.model;

import java.time.Instant;

public record VetAccount(
        Long id,
        String email,
        String fullName,
        String passwordHash,
        String provider,
        String providerSubject,
        Instant createdAt
) {
    @Override
    public String toString() {
        return "VetAccount[id=" + id
                + ", provider=" + provider
                + ", passwordHash=[REDACTED]"
                + ", createdAt=" + createdAt + "]";
    }
}
