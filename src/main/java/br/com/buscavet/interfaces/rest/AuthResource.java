package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.AuthDtos.AuthResponse;
import br.com.buscavet.application.dto.AuthDtos.AuthUserResponse;
import br.com.buscavet.application.dto.AuthDtos.IssuedSession;
import br.com.buscavet.application.dto.AuthDtos.LoginRequest;
import br.com.buscavet.application.dto.AuthDtos.RegisterRequest;
import br.com.buscavet.application.service.AuthContextService;
import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.application.service.SessionTokenService;
import io.quarkus.oidc.OidcSession;
import io.quarkus.oidc.Tenant;
import io.quarkus.oidc.UserInfo;
import io.quarkus.security.Authenticated;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

@Path("/api/auth")
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {
    public static final String SESSION_COOKIE_NAME = "BUSCAVET_SESSION";
    public static final String CSRF_COOKIE_NAME = "BUSCAVET_CSRF";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final AuthService authService;
    private final SessionTokenService tokenService;
    private final AuthContextService authContext;
    private final Instance<OidcSession> oidcSessionInstance;
    private final Instance<UserInfo> userInfoInstance;
    private final String cookieName;
    private final boolean cookieSecure;

    @Inject
    public AuthResource(
            AuthService authService,
            SessionTokenService tokenService,
            AuthContextService authContext,
            Instance<OidcSession> oidcSessionInstance,
            Instance<UserInfo> userInfoInstance,
            @ConfigProperty(name = "buscavet.auth.cookie-name", defaultValue = SESSION_COOKIE_NAME) String cookieName,
            @ConfigProperty(name = "buscavet.auth.cookie-secure", defaultValue = "true") boolean cookieSecure) {
        this.authService = authService;
        this.tokenService = tokenService;
        this.authContext = authContext;
        this.oidcSessionInstance = oidcSessionInstance;
        this.userInfoInstance = userInfoInstance;
        this.cookieName = cookieName;
        this.cookieSecure = cookieSecure;
    }

    @POST
    @Path("/register")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response register(RegisterRequest request) {
        IssuedSession session = authService.register(request);
        return Response.status(Response.Status.CREATED)
                .entity(new AuthResponse(true, session.user()))
                .cookie(buildSessionCookie(session.token()), buildCsrfCookie(generateCsrfToken()))
                .build();
    }

    @POST
    @Path("/login")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response login(LoginRequest request) {
        IssuedSession session = authService.login(request);
        return okWithSessionCookies(session);
    }

    @GET
    @Path("/oidc/{provider}/start")
    public Response startOidcProvider(@PathParam("provider") String provider) {
        String normalized = provider == null ? "" : provider.trim().toLowerCase();
        if (!"google".equals(normalized) && !"microsoft".equals(normalized)) {
            return Response.seeOther(URI.create("/?authError=unsupported_provider")).build();
        }
        return Response.seeOther(URI.create("/api/auth/oidc/" + normalized + "/callback")).build();
    }

    @GET
    @Path("/oidc/google/callback")
    @Tenant("google")
    @Authenticated
    public Response googleCallback() {
        return handleOidcUser("google", resolveUserInfo());
    }

    @GET
    @Path("/oidc/microsoft/callback")
    @Tenant("microsoft")
    @Authenticated
    public Response microsoftCallback() {
        return handleOidcUser("microsoft", resolveUserInfo());
    }

    private UserInfo resolveUserInfo() {
        return (userInfoInstance != null && userInfoInstance.isResolvable()) ? userInfoInstance.get() : null;
    }

    private Response handleOidcUser(String provider, UserInfo userInfo) {
        if (userInfo == null) {
            return Response.seeOther(URI.create("/?authError=oidc_userinfo_missing")).build();
        }
        String email = userInfo.getEmail();
        if (email == null || email.isBlank()) {
            email = userInfo.getString("preferred_username");
        }
        String name = userInfo.getName();
        String subject = userInfo.getSubject();

        if (email == null || email.isBlank() || subject == null || subject.isBlank()) {
            return Response.seeOther(URI.create("/?authError=oidc_identity_missing")).build();
        }

        Boolean emailVerifiedClaim = userInfo.getBoolean("email_verified");
        boolean emailVerified = Boolean.TRUE.equals(emailVerifiedClaim);
        if (!emailVerified) {
            return Response.seeOther(URI.create("/?authError=oidc_email_unverified")).build();
        }

        try {
            IssuedSession session = authService.loginWithVerifiedOidc(provider, email, name, subject, true);
            return Response.seeOther(URI.create("/vet-home.html"))
                    .cookie(buildSessionCookie(session.token()), buildCsrfCookie(generateCsrfToken()))
                    .build();
        } catch (NotAuthorizedException ex) {
            return Response.seeOther(URI.create("/?authError=account_provider_conflict")).build();
        }
    }

    @GET
    @Path("/me")
    public Response me(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(SESSION_COOKIE_NAME) String cookieToken,
            @CookieParam(CSRF_COOKIE_NAME) String csrfCookie) {
        Long accountId = authContext.requireAccountId(authorization, cookieToken);
        AuthUserResponse user = authService.getCurrentUser(accountId);
        Response.ResponseBuilder builder = Response.ok(user);
        if (csrfCookie == null || csrfCookie.isBlank()) {
            builder.cookie(buildCsrfCookie(generateCsrfToken()));
        }
        return builder.build();
    }

    @POST
    @Path("/logout")
    public Response logout(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(SESSION_COOKIE_NAME) String cookieToken) {
        String raw = authContext.extractRawToken(authorization, cookieToken);
        if (raw != null) {
            tokenService.revokeToken(raw);
        }
        if (oidcSessionInstance != null && oidcSessionInstance.isResolvable()) {
            try {
                oidcSessionInstance.get().logout().await().indefinitely();
            } catch (Exception ignored) {
                // Non-OIDC local session
            }
        }
        return Response.ok(Map.of("authenticated", false))
                .cookie(expiredCookie(cookieName, true), expiredCookie(CSRF_COOKIE_NAME, false))
                .build();
    }

    private Response okWithSessionCookies(IssuedSession session) {
        return Response.ok(new AuthResponse(true, session.user()))
                .cookie(buildSessionCookie(session.token()), buildCsrfCookie(generateCsrfToken()))
                .build();
    }

    private NewCookie buildSessionCookie(String token) {
        return new NewCookie.Builder(cookieName)
                .value(token)
                .path("/")
                .maxAge((int) tokenService.ttlSeconds())
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
    }

    private NewCookie buildCsrfCookie(String csrfToken) {
        return new NewCookie.Builder(CSRF_COOKIE_NAME)
                .value(csrfToken)
                .path("/")
                .maxAge((int) tokenService.ttlSeconds())
                .httpOnly(false)
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
    }

    private NewCookie expiredCookie(String name, boolean httpOnly) {
        return new NewCookie.Builder(name)
                .value("")
                .path("/")
                .maxAge(0)
                .httpOnly(httpOnly)
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
    }

    private static String generateCsrfToken() {
        byte[] bytes = new byte[32];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
