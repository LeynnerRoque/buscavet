package br.com.buscavet.domain.port;

import br.com.buscavet.domain.model.templates.VerifiedOidcIdentity;

/**
 * Domain port for cryptographic verification of external OIDC ID Tokens.
 */
public interface OidcIdTokenVerifier {

    /**
     * Verifies an OIDC ID Token signature via JWKS and validates iss, aud, exp, iat, nonce, sub and email_verified.
     *
     * @param provider      Authorized OIDC provider name (e.g. GOOGLE, MICROSOFT)
     * @param idToken       Compact JWS ID Token issued by the provider
     * @param expectedNonce Expected nonce bound to the authentication flow (validated whenever provided)
     * @return Cryptographically verified identity claims
     * @throws jakarta.ws.rs.NotAuthorizedException if any cryptographic or claim validation fails
     */
    VerifiedOidcIdentity verify(String provider, String idToken, String expectedNonce);
}
