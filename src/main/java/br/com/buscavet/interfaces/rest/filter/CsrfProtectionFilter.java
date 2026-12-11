package br.com.buscavet.interfaces.rest.filter;

import br.com.buscavet.interfaces.rest.AuthResource;
import jakarta.annotation.Priority;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.Cookie;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Set;

/**
 * Proteção CSRF Double-Submit Cookie (BV-SEC-003 / BV-SEC-008):
 * - Ativada em requisições mutáveis (POST, PUT, PATCH, DELETE) autenticadas via cookie BUSCAVET_SESSION;
 * - Exige cabeçalho X-CSRF-Token igual (em tempo constante) ao cookie BUSCAVET_CSRF;
 * - Requisições que utilizam exclusivamente Authorization: Bearer (sem cookie de sessão) não sofrem CSRF.
 */
@Provider
@Priority(Priorities.AUTHENTICATION + 10)
public class CsrfProtectionFilter implements ContainerRequestFilter {
    public static final String CSRF_HEADER_NAME = "X-CSRF-Token";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");
    private static final Set<String> PUBLIC_EXEMPT_PATHS = Set.of(
            "api/auth/login",
            "api/auth/register"
    );

    @Override
    public void filter(ContainerRequestContext requestContext) {
        String method = requestContext.getMethod();
        if (method == null || SAFE_METHODS.contains(method.toUpperCase())) {
            return;
        }

        String path = normalizePath(requestContext.getUriInfo().getPath());
        if (PUBLIC_EXEMPT_PATHS.contains(path) || path.startsWith("api/vet-portal/public/")) {
            return;
        }

        Map<String, Cookie> cookies = requestContext.getCookies();
        Cookie sessionCookie = cookies != null ? cookies.get(AuthResource.SESSION_COOKIE_NAME) : null;
        if (sessionCookie == null || sessionCookie.getValue() == null || sessionCookie.getValue().isBlank()) {
            // Sem cookie de sessão (cliente anônimo ou autenticado apenas via Bearer/Admin header)
            return;
        }

        Cookie csrfCookie = cookies.get(AuthResource.CSRF_COOKIE_NAME);
        String csrfHeader = requestContext.getHeaderString(CSRF_HEADER_NAME);

        if (csrfCookie == null || csrfCookie.getValue() == null || csrfCookie.getValue().isBlank()
                || csrfHeader == null || csrfHeader.isBlank()
                || !MessageDigest.isEqual(
                        csrfCookie.getValue().trim().getBytes(StandardCharsets.UTF_8),
                        csrfHeader.trim().getBytes(StandardCharsets.UTF_8))) {
            requestContext.abortWith(Response.status(Response.Status.FORBIDDEN)
                    .type(MediaType.APPLICATION_JSON)
                    .entity(Map.of("message", "Token CSRF ausente ou inválido"))
                    .build());
        }
    }

    private static String normalizePath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String trimmed = rawPath.startsWith("/") ? rawPath.substring(1) : rawPath;
        return trimmed.endsWith("/") && trimmed.length() > 1 ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
