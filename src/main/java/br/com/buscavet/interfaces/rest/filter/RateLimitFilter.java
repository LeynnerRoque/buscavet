package br.com.buscavet.interfaces.rest.filter;

import br.com.buscavet.domain.repository.RateLimiter;
import io.vertx.core.http.HttpServerRequest;
import jakarta.annotation.Priority;
import jakarta.inject.Inject;
import jakarta.ws.rs.Priorities;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.Map;

/**
 * Filtro de Rate Limiting proporcional ao risco por rota e origem (BV-SEC-010).
 */
@Provider
@Priority(Priorities.AUTHENTICATION - 20)
public class RateLimitFilter implements ContainerRequestFilter {
    private static final long WINDOW_SECONDS = 60L;

    private final RateLimiter rateLimiter;
    private final boolean enabled;
    private final int authPerMinute;
    private final int serviceRequestsPerMinute;
    private final int geocodingPerMinute;
    private final int adminReloadPerMinute;

    @Context
    HttpServerRequest httpRequest;

    @Inject
    public RateLimitFilter(
            RateLimiter rateLimiter,
            @ConfigProperty(name = "buscavet.ratelimit.enabled", defaultValue = "true") boolean enabled,
            @ConfigProperty(name = "buscavet.ratelimit.auth-per-minute", defaultValue = "15") int authPerMinute,
            @ConfigProperty(name = "buscavet.ratelimit.service-requests-per-minute", defaultValue = "10") int serviceRequestsPerMinute,
            @ConfigProperty(name = "buscavet.ratelimit.geocoding-per-minute", defaultValue = "30") int geocodingPerMinute,
            @ConfigProperty(name = "buscavet.ratelimit.admin-reload-per-minute", defaultValue = "3") int adminReloadPerMinute) {
        this.rateLimiter = rateLimiter;
        this.enabled = enabled;
        this.authPerMinute = authPerMinute;
        this.serviceRequestsPerMinute = serviceRequestsPerMinute;
        this.geocodingPerMinute = geocodingPerMinute;
        this.adminReloadPerMinute = adminReloadPerMinute;
    }

    @Override
    public void filter(ContainerRequestContext requestContext) {
        if (!enabled) {
            return;
        }
        String method = requestContext.getMethod() == null ? "" : requestContext.getMethod().toUpperCase();
        String path = normalizePath(requestContext.getUriInfo().getPath());

        String bucket = null;
        int limit = 0;

        if ("POST".equals(method) && (path.equals("api/auth/login") || path.equals("api/auth/register"))) {
            bucket = "auth";
            limit = authPerMinute;
        } else if ("POST".equals(method) && path.startsWith("api/vet-portal/public/profiles/") && path.endsWith("/service-requests")) {
            bucket = "service-requests";
            limit = serviceRequestsPerMinute;
        } else if ("GET".equals(method) && path.equals("api/geocoding/search")) {
            bucket = "geocoding";
            limit = geocodingPerMinute;
        } else if ("POST".equals(method) && path.equals("api/establishments/reload")) {
            bucket = "admin-reload";
            limit = adminReloadPerMinute;
        }

        if (bucket == null || limit <= 0) {
            return;
        }

        String clientKey = resolveClientIp(requestContext);
        RateLimiter.Decision decision = rateLimiter.tryConsume(bucket + ":" + clientKey, limit, WINDOW_SECONDS);
        if (!decision.allowed()) {
            if (decision.backendUnavailable()) {
                requestContext.abortWith(Response.status(Response.Status.SERVICE_UNAVAILABLE)
                        .header("Retry-After", String.valueOf(decision.retryAfterSeconds()))
                        .type(MediaType.APPLICATION_JSON)
                        .entity(Map.of(
                                "message", "Serviço de proteção temporariamente indisponível. Tente novamente em instantes.",
                                "retryAfterSeconds", decision.retryAfterSeconds()))
                        .build());
                return;
            }
            requestContext.abortWith(Response.status(429)
                    .header("Retry-After", String.valueOf(decision.retryAfterSeconds()))
                    .type(MediaType.APPLICATION_JSON)
                    .entity(Map.of(
                            "message", "Muitas solicitações em pouco tempo. Tente novamente em instantes.",
                            "retryAfterSeconds", decision.retryAfterSeconds()))
                    .build());
        }
    }

    private String resolveClientIp(ContainerRequestContext ctx) {
        String forwarded = ctx.getHeaderString("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isEmpty()) {
                return first;
            }
        }
        if (httpRequest != null && httpRequest.remoteAddress() != null) {
            return httpRequest.remoteAddress().host();
        }
        return "unknown";
    }

    private static String normalizePath(String rawPath) {
        if (rawPath == null) {
            return "";
        }
        String trimmed = rawPath.startsWith("/") ? rawPath.substring(1) : rawPath;
        return trimmed.endsWith("/") && trimmed.length() > 1 ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
