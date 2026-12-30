package br.com.buscavet.infrastructure.security;

import io.quarkus.vertx.http.runtime.filters.Filters;
import io.vertx.core.http.HttpServerResponse;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Applies defense-in-depth HTTP security headers globally across static pages and REST endpoints.
 * Registered on the Vert.x Router so HTML/JS/CSS assets receive the exact same protections as /api/*.
 */
@ApplicationScoped
public class SecurityHeadersFilter {

    public static final String DEFAULT_CSP = String.join("; ",
            "default-src 'self'",
            "script-src 'self' https://unpkg.com",
            "worker-src 'self' blob:",
            "child-src 'self' blob:",
            "style-src 'self' 'unsafe-inline' https://unpkg.com https://fonts.googleapis.com",
            "font-src 'self' https://fonts.gstatic.com https://tiles.openfreemap.org data:",
            "img-src 'self' data: blob: https://lh3.googleusercontent.com https://lh4.googleusercontent.com https://lh5.googleusercontent.com https://lh6.googleusercontent.com https://graph.microsoft.com https://tiles.openfreemap.org",
            "connect-src 'self' https://tiles.openfreemap.org https://router.project-osrm.org https://unpkg.com",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'"
    );

    public static final String PERMISSIONS_POLICY = "geolocation=(self), camera=(), microphone=(), payment=(), usb=()";
    public static final String HSTS_VALUE = "max-age=31536000; includeSubDomains";

    private final boolean hstsEnabled;

    public SecurityHeadersFilter(
            @ConfigProperty(name = "buscavet.security.hsts-enabled", defaultValue = "false") boolean hstsEnabled) {
        this.hstsEnabled = hstsEnabled;
    }

    void register(@Observes Filters filters) {
        filters.register(ctx -> {
            String path = ctx.normalizedPath();
            ctx.addHeadersEndHandler(v -> applyHeaders(ctx.response(), path));
            ctx.next();
        }, 100);
    }

    void applyHeaders(HttpServerResponse response, String path) {
        setIfAbsent(response, "X-Content-Type-Options", "nosniff");
        setIfAbsent(response, "X-Frame-Options", "DENY");
        setIfAbsent(response, "Permissions-Policy", PERMISSIONS_POLICY);

        boolean isPasswordRecoveryPath = path != null
                && (path.startsWith("/api/auth/password/") || "/reset-password.html".equals(path));
        if (isPasswordRecoveryPath) {
            response.putHeader("Referrer-Policy", "no-referrer");
            response.putHeader("Cache-Control", "no-store");
            response.putHeader("Pragma", "no-cache");
        } else {
            setIfAbsent(response, "Referrer-Policy", "strict-origin-when-cross-origin");
        }

        boolean isSwaggerUi = path != null && path.startsWith("/q/swagger-ui");
        if (!isSwaggerUi) {
            setIfAbsent(response, "Content-Security-Policy", DEFAULT_CSP);
        }
        if (hstsEnabled) {
            setIfAbsent(response, "Strict-Transport-Security", HSTS_VALUE);
        }
    }

    private static void setIfAbsent(HttpServerResponse response, String name, String value) {
        if (!response.headers().contains(name)) {
            response.putHeader(name, value);
        }
    }
}
