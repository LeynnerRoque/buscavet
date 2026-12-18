package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.AuthDtos.AuthResponse;
import br.com.buscavet.application.dto.AuthDtos.AuthUserResponse;
import br.com.buscavet.application.dto.AuthDtos.EnableRoleRequest;
import br.com.buscavet.application.dto.AuthDtos.LoginRequest;
import br.com.buscavet.application.dto.AuthDtos.OidcLoginRequest;
import br.com.buscavet.application.dto.AuthDtos.RegisterRequest;
import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.domain.model.AccountRole;
import io.quarkus.oidc.OidcSession;
import io.quarkus.oidc.Tenant;
import io.quarkus.oidc.UserInfo;
import io.quarkus.security.Authenticated;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;

@Path("/api/auth")
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {
    public static final String OIDC_ROLE_COOKIE = "BUSCAVET_OIDC_ROLE";

    private final AuthService authService;
    private final SessionTokenService tokenService;
    private final Instance<OidcSession> oidcSessionInstance;
    private final String cookieName;

    @Inject
    Instance<UserInfo> userInfoInstance;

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
    @Path("/oidc/google/start")
    @Tenant("google")
    @Authenticated
    @Produces({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
    public Response startGoogle(
            @QueryParam("role") String roleQuery,
            @CookieParam(OIDC_ROLE_COOKIE) String roleCookie) {
        UserInfo info = userInfoInstance != null && userInfoInstance.isResolvable() ? userInfoInstance.get() : null;
        return handleOidcUser("google", info, resolveOidcRole(roleQuery, roleCookie));
    }

    @GET
    @Path("/oidc/microsoft/start")
    @Tenant("microsoft")
    @Authenticated
    @Produces({ MediaType.APPLICATION_JSON, MediaType.WILDCARD })
    public Response startMicrosoft(
            @QueryParam("role") String roleQuery,
            @CookieParam(OIDC_ROLE_COOKIE) String roleCookie) {
        UserInfo info = userInfoInstance != null && userInfoInstance.isResolvable() ? userInfoInstance.get() : null;
        return handleOidcUser("microsoft", info, resolveOidcRole(roleQuery, roleCookie));
    }

    @POST
    @Path("/roles")
    @Consumes(MediaType.APPLICATION_JSON)
    public AuthUserResponse enableRole(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            EnableRoleRequest request) {
        Long accountId = resolveAccountId(authorization, cookieToken);
        return authService.enableRole(accountId, request);
    }

    private Response handleOidcUser(String provider, UserInfo info, AccountRole requestedRole) {
        String email = info != null ? info.getEmail() : null;
        if ((email == null || email.isBlank()) && info != null) {
            email = info.getString("preferred_username");
        }
        String name = info != null ? info.getName() : null;
        String subject = info != null ? info.getSubject() : null;
        String picture = info != null ? info.getString("picture") : null;

        if (email == null || email.isBlank()) {
            return Response.seeOther(URI.create("/?authError=oidc_email_missing")).build();
        }
        try {
            AuthResponse res = authService.loginWithOidc(
                    new OidcLoginRequest(provider, email, name, subject, requestedRole.name(), picture));
            NewCookie cookie = new NewCookie.Builder(cookieName)
                    .value(res.token())
                    .path("/")
                    .httpOnly(true)
                    .sameSite(NewCookie.SameSite.LAX)
                    .build();
            NewCookie clearRoleCookie = new NewCookie.Builder(OIDC_ROLE_COOKIE)
                    .value("")
                    .path("/")
                    .maxAge(0)
                    .sameSite(NewCookie.SameSite.LAX)
                    .build();
            String destination = resolveHomeDestination(res.user(), requestedRole);
            return Response.seeOther(URI.create(destination))
                    .cookie(cookie, clearRoleCookie)
                    .build();
        } catch (jakarta.ws.rs.ForbiddenException ex) {
            return Response.seeOther(URI.create("/?authError=role_mismatch&role=" + requestedRole.name())).build();
        } catch (BadRequestException ex) {
            return Response.seeOther(URI.create("/?authError=oidc_account_conflict")).build();
        }
    }

    private AccountRole resolveOidcRole(String roleQuery, String roleCookie) {
        if (roleQuery != null && !roleQuery.isBlank()) {
            return AccountRole.fromStringOrDefault(roleQuery, AccountRole.VETERINARIAN);
        }
        return AccountRole.fromStringOrDefault(roleCookie, AccountRole.VETERINARIAN);
    }

    private String resolveHomeDestination(AuthUserResponse user, AccountRole requestedRole) {
        boolean isTutor = user.roles() != null && user.roles().contains(AccountRole.TUTOR.name());
        boolean isVet = user.roles() != null && user.roles().contains(AccountRole.VETERINARIAN.name());
        if (isTutor && isVet) {
            return requestedRole == AccountRole.TUTOR ? "/user-home.html" : "/vet-home.html";
        }
        return isTutor ? "/user-home.html" : "/vet-home.html";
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
        NewCookie clearRole = new NewCookie.Builder(OIDC_ROLE_COOKIE)
                .value("")
                .path("/")
                .maxAge(0)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        return Response.ok().cookie(expired, clearRole).build();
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
