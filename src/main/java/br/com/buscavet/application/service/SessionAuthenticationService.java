package br.com.buscavet.application.service;

import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.VerifiedSession;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;

/**
 * Single centralized validator for BuscaVet session authentication across both Cookie (BUSCAVET_SESSION)
 * and Authorization: Bearer headers.
 *
 * Security invariants:
 * - Cookie and Bearer validate through the exact same HMAC-SHA256 + revocation check.
 * - If both Cookie and Bearer are sent in the same request, both MUST be valid and refer to the SAME accountId;
 *   otherwise authentication is rejected with 401 Unauthorized.
 */
@ApplicationScoped
@Slf4j
public class SessionAuthenticationService {

    private final SessionTokenService tokenService;
    private final AuthService authService;

    @Inject
    public SessionAuthenticationService(SessionTokenService tokenService, AuthService authService) {
        this.tokenService = tokenService;
        this.authService = authService;
    }

    public Optional<VerifiedSession> resolveSession(String authorizationHeader, String cookieToken) {
        String bearerToken = extractBearerTokenOrThrow(authorizationHeader);
        String cookie = (cookieToken != null && !cookieToken.isBlank()) ? cookieToken.trim() : null;

        if (bearerToken == null && cookie == null) {
            return Optional.empty();
        }

        if (bearerToken != null && cookie != null) {
            VerifiedSession bearerSession = verifyActiveCredentials(
                    tokenService.verify(bearerToken)
                            .orElseThrow(() -> unauthorized("Token Bearer inválido, expirado ou revogado.")));
            VerifiedSession cookieSession = verifyActiveCredentials(
                    tokenService.verify(cookie)
                            .orElseThrow(() -> unauthorized("Cookie de sessão inválido, expirado ou revogado.")));
            if (!bearerSession.accountId().equals(cookieSession.accountId())) {
                log.warn("AUTH_CREDENTIAL_CONFLICT reason=cookie_and_bearer_identity_mismatch");
                throw unauthorized("Credenciais conflitantes entre cookie e Authorization Bearer.");
            }
            return Optional.of(bearerSession);
        }

        String raw = bearerToken != null ? bearerToken : cookie;
        VerifiedSession session = verifyActiveCredentials(
                tokenService.verify(raw)
                        .orElseThrow(() -> unauthorized("Sessão inválida, expirada ou revogada.")));
        return Optional.of(session);
    }

    private VerifiedSession verifyActiveCredentials(VerifiedSession session) {
        long currentVersion = authService.getCredentialsVersion(session.accountId());
        if (currentVersion < 1L || session.credentialsVersion() != currentVersion) {
            log.warn("AUTH_SESSION_INVALIDATED accountId={} reason=credentials_version_mismatch", session.accountId());
            throw unauthorized("Sessão invalidada após atualização de credenciais. Faça login novamente.");
        }
        return session;
    }

    public Long requireAccountId(String authorizationHeader, String cookieToken) {
        return resolveSession(authorizationHeader, cookieToken)
                .map(VerifiedSession::accountId)
                .orElseThrow(() -> unauthorized("Autenticação necessária."));
    }

    public Long requireAccountId(String authorizationHeader, String cookieToken, AccountRole requiredRole) {
        Long accountId = requireAccountId(authorizationHeader, cookieToken);
        if (requiredRole != null) {
            authService.requireRole(accountId, requiredRole);
        }
        return accountId;
    }

    /**
     * Revokes the session(s) presented in a logout request (cookie and/or Bearer).
     */
    public void revokePresentedSessions(String authorizationHeader, String cookieToken) {
        String bearerToken = extractBearerTokenLenient(authorizationHeader);
        String cookie = (cookieToken != null && !cookieToken.isBlank()) ? cookieToken.trim() : null;

        if (bearerToken != null) {
            tokenService.revokeToken(bearerToken);
        }
        if (cookie != null && !cookie.equals(bearerToken)) {
            tokenService.revokeToken(cookie);
        }
    }

    private static String extractBearerTokenOrThrow(String authorizationHeader) {
        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            return null;
        }
        String trimmed = authorizationHeader.trim();
        if (trimmed.length() < 7 || !trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw unauthorized("Esquema de autenticação Authorization inválido.");
        }
        String token = trimmed.substring(7).trim();
        if (token.isBlank()) {
            throw unauthorized("Token Bearer ausente.");
        }
        return token;
    }

    private static String extractBearerTokenLenient(String authorizationHeader) {
        if (authorizationHeader == null || authorizationHeader.isBlank()) {
            return null;
        }
        String trimmed = authorizationHeader.trim();
        if (trimmed.length() < 7 || !trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = trimmed.substring(7).trim();
        return token.isBlank() ? null : token;
    }

    private static NotAuthorizedException unauthorized(String message) {
        return new NotAuthorizedException(message, Response.status(Response.Status.UNAUTHORIZED).build());
    }
}
