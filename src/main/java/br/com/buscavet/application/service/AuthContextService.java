package br.com.buscavet.application.service;

import br.com.buscavet.application.service.SessionTokenService.SessionClaims;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotAuthorizedException;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;

/**
 * Serviço centralizado de resolução de identidade e controle de autorização (fail-closed).
 */
@ApplicationScoped
public class AuthContextService {
    private static final int MIN_ADMIN_TOKEN_BYTES = 24;

    private final SessionTokenService tokenService;
    private final byte[] adminTokenBytes;

    @Inject
    public AuthContextService(
            SessionTokenService tokenService,
            @ConfigProperty(name = "buscavet.admin.api-token") Optional<String> adminTokenOpt) {
        this.tokenService = tokenService;
        String token = adminTokenOpt.map(String::trim).orElse("");
        this.adminTokenBytes = token.getBytes(StandardCharsets.UTF_8).length >= MIN_ADMIN_TOKEN_BYTES
                ? token.getBytes(StandardCharsets.UTF_8)
                : null;
    }

    public String extractRawToken(String authorizationHeader, String sessionCookie) {
        if (authorizationHeader != null && authorizationHeader.regionMatches(true, 0, "Bearer ", 0, 7)) {
            String candidate = authorizationHeader.substring(7).trim();
            if (!candidate.isEmpty()) {
                return candidate;
            }
        }
        if (sessionCookie != null && !sessionCookie.isBlank()) {
            return sessionCookie.trim();
        }
        return null;
    }

    public SessionClaims requireAuthenticated(String authorizationHeader, String sessionCookie) {
        String raw = extractRawToken(authorizationHeader, sessionCookie);
        SessionClaims claims = tokenService.verifyAndExtractClaims(raw);
        if (claims == null) {
            throw new NotAuthorizedException("Autenticação necessária");
        }
        return claims;
    }

    public Long requireAccountId(String authorizationHeader, String sessionCookie) {
        return requireAuthenticated(authorizationHeader, sessionCookie).accountId();
    }

    public boolean isValidAdminToken(String providedAdminToken) {
        if (adminTokenBytes == null || providedAdminToken == null || providedAdminToken.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                providedAdminToken.trim().getBytes(StandardCharsets.UTF_8),
                adminTokenBytes);
    }

    public String requireAdmin(String authorizationHeader, String sessionCookie, String adminTokenHeader) {
        if (isValidAdminToken(adminTokenHeader)) {
            return "admin-token";
        }
        String raw = extractRawToken(authorizationHeader, sessionCookie);
        SessionClaims claims = tokenService.verifyAndExtractClaims(raw);
        if (claims == null) {
            throw new NotAuthorizedException("Autenticação administrativa obrigatória");
        }
        if (!"ADMIN".equalsIgnoreCase(claims.role())) {
            throw new ForbiddenException("Permissão administrativa obrigatória");
        }
        return "account:" + claims.accountId();
    }
}
