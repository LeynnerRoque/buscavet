package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.AuthDtos.AuthResponse;
import br.com.buscavet.application.dto.AuthDtos.AuthUserResponse;
import br.com.buscavet.application.dto.AuthDtos.LoginRequest;
import br.com.buscavet.application.dto.AuthDtos.OidcLoginRequest;
import br.com.buscavet.application.dto.AuthDtos.RegisterRequest;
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
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;

@Path("/api/auth")
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {
    private final AuthService authService;
    private final SessionTokenService tokenService;
    private final Instance<OidcSession> oidcSessionInstance;
    private final String cookieName;

    @Inject
    public AuthResource(
            AuthService authService,
            SessionTokenService tokenService,
            Instance<OidcSession> oidcSessionInstance,
            @ConfigProperty(name = "buscavet.auth.cookie-name", defaultValue = "BUSCAVET_SESSION") String cookieName) {
        this.authService = authService;
        this.tokenService = tokenService;
        this.oidcSessionInstance = oidcSessionInstance;
        this.cookieName = cookieName;
    }

    @POST
    @Path("/register")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response register(RegisterRequest request) {
        AuthResponse res = authService.register(request);
        return okWithSessionCookie(res);
    }

    @POST
    @Path("/login")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response login(LoginRequest request) {
        AuthResponse res = authService.login(request);
        return okWithSessionCookie(res);
    }

    @POST
    @Path("/oidc/exchange")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response exchangeOidc(OidcLoginRequest request) {
        AuthResponse res = authService.loginWithOidc(request);
        return okWithSessionCookie(res);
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
    public Response googleCallback(UserInfo userInfo) {
        return handleOidcUser("google", userInfo);
    }

    @GET
    @Path("/oidc/microsoft/callback")
    @Tenant("microsoft")
    @Authenticated
    public Response microsoftCallback(UserInfo userInfo) {
        return handleOidcUser("microsoft", userInfo);
    }

    private Response handleOidcUser(String provider, UserInfo userInfo) {
        String email = userInfo != null ? userInfo.getEmail() : null;
        if ((email == null || email.isBlank()) && userInfo != null) {
            email = userInfo.getString("preferred_username");
        }
        String name = userInfo != null ? userInfo.getName() : null;
        String subject = userInfo != null ? userInfo.getSubject() : null;

        if (email == null || email.isBlank()) {
            return Response.seeOther(URI.create("/?authError=oidc_email_missing")).build();
        }
        AuthResponse res = authService.loginWithOidc(new OidcLoginRequest(provider, email, name, subject));
        NewCookie cookie = new NewCookie.Builder(cookieName)
                .value(res.token())
                .path("/")
                .httpOnly(true)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        return Response.seeOther(URI.create("/vet-home.html")).cookie(cookie).build();
    }

    @GET
    @Path("/me")
    public AuthUserResponse me(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = resolveAccountId(authorization, cookieToken);
        return authService.getCurrentUser(accountId);
    }

    @POST
    @Path("/logout")
    public Response logout() {
        if (oidcSessionInstance != null && oidcSessionInstance.isResolvable()) {
            try {
                oidcSessionInstance.get().logout().await().indefinitely();
            } catch (Exception ignored) {
            }
        }
        NewCookie expired = new NewCookie.Builder(cookieName)
                .value("")
                .path("/")
                .maxAge(0)
                .httpOnly(true)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        return Response.ok().cookie(expired).build();
    }

    private Long resolveAccountId(String authorization, String cookieToken) {
        String raw = null;
        if (authorization != null && authorization.toLowerCase().startsWith("bearer ")) {
            raw = authorization.substring(7).trim();
        } else if (cookieToken != null && !cookieToken.isBlank()) {
            raw = cookieToken.trim();
        }
        return tokenService.verifyAndExtractAccountId(raw);
    }

    private Response okWithSessionCookie(AuthResponse res) {
        NewCookie cookie = new NewCookie.Builder(cookieName)
                .value(res.token())
                .path("/")
                .httpOnly(true)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        return Response.ok(res).cookie(cookie).build();
    }
}