package br.com.buscavet.domain.model.templates;

import java.time.Instant;

/**
 * Identity cryptographically verified from an OIDC provider ID Token (JWKS signature + standard claims).
 */
public record VerifiedOidcIdentity(
        String provider,
        String subject,
        String email,
        boolean emailVerified,
        String fullName,
        String pictureUrl,
        String issuer,
        String audience,
        String nonce,
        Instant issuedAt,
        Instant expiresAt
) {}
