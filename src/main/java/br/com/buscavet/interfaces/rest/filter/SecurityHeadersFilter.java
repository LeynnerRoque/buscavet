package br.com.buscavet.interfaces.rest.filter;

import io.vertx.ext.web.Router;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Aplica cabeçalhos HTTP de segurança em 100% das respostas (estáticos HTML/JS/CSS e APIs REST).
 *
 * Controles implementados (BV-SEC-011):
 * - Content-Security-Policy (sem unsafe-inline / unsafe-eval em script-src, compatível com MapLibre GL)
 * - Strict-Transport-Security (em conexões HTTPS / proxy HTTPS)
 * - X-Content-Type-Options: nosniff
 * - X-Frame-Options: DENY (complemento a frame-ancestors 'none')
 * - Referrer-Policy: strict-origin-when-cross-origin
 * - Permissions-Policy: geolocation=(self), camera=(), microphone=(), payment=()
 * - Cache-Control: no-store, no-cache, must-revalidate, private em rotas autenticadas e de sessão
 */
@ApplicationScoped
public class SecurityHeadersFilter {
    private static final String CSP_POLICY = String.join("; ",
            "default-src 'self'",
            "script-src 'self' https://unpkg.com",
            "style-src 'self' 'unsafe-inline' https://unpkg.com https://fonts.googleapis.com",
            "font-src 'self' https://fonts.gstatic.com data:",
            "img-src 'self' data: blob: https://tiles.openfreemap.org",
            "connect-src 'self' https://tiles.openfreemap.org https://unpkg.com",
            "worker-src 'self' blob:",
            "child-src 'self' blob:",
            "object-src 'none'",
            "base-uri 'self'",
            "form-action 'self'",
            "frame-ancestors 'none'"
    );

    private static final String PERMISSIONS_POLICY =
            "geolocation=(self), camera=(), microphone=(), payment=(), usb=()";

    private final boolean hstsEnabled;

    public SecurityHeadersFilter(
            @ConfigProperty(name = "buscavet.security.hsts-enabled", defaultValue = "true") boolean hstsEnabled) {
        this.hstsEnabled = hstsEnabled;
    }

    public void registerRoutes(@Observes Router router) {
        router.route().order(-1000).handler(rc -> {
            String path = rc.normalizedPath() == null ? "" : rc.normalizedPath();

            rc.response().putHeader("X-Content-Type-Options", "nosniff");
            rc.response().putHeader("X-Frame-Options", "DENY");
            rc.response().putHeader("Referrer-Policy", "strict-origin-when-cross-origin");
            rc.response().putHeader("Permissions-Policy", PERMISSIONS_POLICY);
            rc.response().putHeader("Content-Security-Policy", CSP_POLICY);

            String forwardedProto = rc.request().getHeader("X-Forwarded-Proto");
            boolean isHttps = rc.request().isSSL() || "https".equalsIgnoreCase(forwardedProto);
            if (hstsEnabled && isHttps) {
                rc.response().putHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
            }

            if (isPrivateOrAuthPath(path)) {
                rc.response().putHeader("Cache-Control", "no-store, no-cache, must-revalidate, private");
                rc.response().putHeader("Pragma", "no-cache");
            }

            rc.next();
        });
    }

    private static boolean isPrivateOrAuthPath(String path) {
        return path.startsWith("/api/auth/")
                || path.startsWith("/api/vet-portal/me")
                || path.equals("/vet-home.html");
    }
}
