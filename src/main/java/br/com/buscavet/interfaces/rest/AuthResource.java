package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.AuthDtos.AuthResponse;
import br.com.buscavet.application.dto.AuthDtos.AuthUserResponse;
import br.com.buscavet.application.dto.AuthDtos.EnableRoleRequest;
import br.com.buscavet.application.dto.AuthDtos.ForgotPasswordRequest;
import br.com.buscavet.application.dto.AuthDtos.GenericAuthMessageResponse;
import br.com.buscavet.application.dto.AuthDtos.LoginRequest;
import br.com.buscavet.application.dto.AuthDtos.OidcExchangeRequest;
import br.com.buscavet.application.dto.AuthDtos.OidcLoginRequest;
import br.com.buscavet.application.dto.AuthDtos.RegisterRequest;
import br.com.buscavet.application.dto.AuthDtos.ResetPasswordRequest;
import br.com.buscavet.application.dto.AuthDtos.ValidateResetTokenRequest;
import br.com.buscavet.application.dto.AuthDtos.ValidateResetTokenResponse;
import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.application.service.PasswordRecoveryService;
import br.com.buscavet.application.service.SessionAuthenticationService;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.infrastructure.security.ClientIpResolver;
import io.quarkus.oidc.OidcSession;
import io.quarkus.oidc.Tenant;
import io.quarkus.oidc.UserInfo;
import io.quarkus.security.Authenticated;
import io.vertx.ext.web.RoutingContext;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.NewCookie;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Path("/api/auth")
@Produces(MediaType.APPLICATION_JSON)
public class AuthResource {
    public static final String OIDC_ROLE_COOKIE = "BUSCAVET_OIDC_ROLE";
    public static final String OIDC_STATE_COOKIE = "BUSCAVET_OIDC_STATE";

    private final AuthService authService;
    private final PasswordRecoveryService passwordRecoveryService;
    private final SessionAuthenticationService sessionAuth;
    private final ClientIpResolver clientIpResolver;
    private final Instance<OidcSession> oidcSessionInstance;
    private final String cookieName;
    private final boolean cookieSecure;

    @Inject
    Instance<UserInfo> userInfoInstance;

    @Inject
    public AuthResource(
            AuthService authService,
            PasswordRecoveryService passwordRecoveryService,
            SessionAuthenticationService sessionAuth,
            ClientIpResolver clientIpResolver,
            Instance<OidcSession> oidcSessionInstance,
            @ConfigProperty(name = "buscavet.auth.cookie-name", defaultValue = "BUSCAVET_SESSION") String cookieName,
            @ConfigProperty(name = "buscavet.auth.cookie-secure", defaultValue = "false") boolean cookieSecure) {
        this.authService = authService;
        this.passwordRecoveryService = passwordRecoveryService;
        this.sessionAuth = sessionAuth;
        this.clientIpResolver = clientIpResolver;
        this.oidcSessionInstance = oidcSessionInstance;
        this.cookieName = cookieName;
        this.cookieSecure = cookieSecure;
    }

    @POST
    @Path("/register")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response register(
            RegisterRequest request,
            @HeaderParam("X-Forwarded-For") String forwardedFor,
            @HeaderParam("X-BuscaVet-Client") String clientType,
            @HeaderParam("Sec-Fetch-Mode") String secFetchMode,
            @Context RoutingContext routingContext) {
        String clientOrigin = clientIpResolver.resolve(routingContext, forwardedFor);
        AuthResponse res = authService.register(request, clientOrigin);
        return okWithSessionCookie(res, isBrowserWebClient(clientType, secFetchMode));
    }

    @POST
    @Path("/login")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response login(
            LoginRequest request,
            @HeaderParam("X-Forwarded-For") String forwardedFor,
            @HeaderParam("X-BuscaVet-Client") String clientType,
            @HeaderParam("Sec-Fetch-Mode") String secFetchMode,
            @Context RoutingContext routingContext) {
        String clientOrigin = clientIpResolver.resolve(routingContext, forwardedFor);
        AuthResponse res = authService.login(request, clientOrigin);
        return okWithSessionCookie(res, isBrowserWebClient(clientType, secFetchMode));
    }

    @POST
    @Path("/password/forgot")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response forgotPassword(
            ForgotPasswordRequest request,
            @HeaderParam("X-Forwarded-For") String forwardedFor,
            @Context RoutingContext routingContext) {
        String clientIp = clientIpResolver.resolve(routingContext, forwardedFor);
        GenericAuthMessageResponse res = passwordRecoveryService.requestPasswordRecovery(request, clientIp);
        return Response.ok(res)
                .header("Cache-Control", "no-store")
                .header("Pragma", "no-cache")
                .build();
    }

    @POST
    @Path("/password/validate-reset-token")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response validateResetToken(
            ValidateResetTokenRequest request,
            @HeaderParam("X-Forwarded-For") String forwardedFor,
            @Context RoutingContext routingContext) {
        String clientIp = clientIpResolver.resolve(routingContext, forwardedFor);
        ValidateResetTokenResponse res = passwordRecoveryService.validateResetToken(request, clientIp);
        return Response.ok(res)
                .header("Cache-Control", "no-store")
                .header("Pragma", "no-cache")
                .build();
    }

    @POST
    @Path("/password/reset")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response resetPassword(
            ResetPasswordRequest request,
            @HeaderParam("X-Forwarded-For") String forwardedFor,
            @Context RoutingContext routingContext) {
        String clientIp = clientIpResolver.resolve(routingContext, forwardedFor);
        GenericAuthMessageResponse res = passwordRecoveryService.resetPassword(request, clientIp);
        NewCookie clearSession = new NewCookie.Builder(cookieName)
                .value("")
                .path("/")
                .maxAge(0)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        return Response.ok(res)
                .cookie(clearSession)
                .header("Cache-Control", "no-store")
                .header("Pragma", "no-cache")
                .build();
    }

    @POST
    @Path("/oidc/exchange")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response exchangeOidc(
            OidcExchangeRequest request,
            @CookieParam(OIDC_STATE_COOKIE) String stateCookie,
            @HeaderParam("X-BuscaVet-Client") String clientType,
            @HeaderParam("Sec-Fetch-Mode") String secFetchMode) {
        if (request == null || request.idToken() == null || request.idToken().isBlank()) {
            throw new NotAuthorizedException("ID Token OIDC válido é obrigatório.", Response.status(Response.Status.UNAUTHORIZED).build());
        }
        if (stateCookie != null && !stateCookie.isBlank()) {
            if (request.state() == null || request.state().isBlank()
                    || !MessageDigest.isEqual(
                    stateCookie.trim().getBytes(StandardCharsets.UTF_8),
                    request.state().trim().getBytes(StandardCharsets.UTF_8))) {
                throw new NotAuthorizedException("Parâmetro state OIDC inválido ou divergente.", Response.status(Response.Status.UNAUTHORIZED).build());
            }
        }
        AuthResponse res = authService.exchangeOidcIdToken(request);
        return okWithSessionCookie(res, isBrowserWebClient(clientType, secFetchMode));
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
        Long accountId = sessionAuth.requireAccountId(authorization, cookieToken);
        return authService.enableRole(accountId, request);
    }

    @GET
    @Path("/me")
    public AuthUserResponse me(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = sessionAuth.requireAccountId(authorization, cookieToken);
        return authService.getCurrentUser(accountId);
    }

    @POST
    @Path("/logout")
    public Response logout(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        sessionAuth.revokePresentedSessions(authorization, cookieToken);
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
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        NewCookie clearRole = new NewCookie.Builder(OIDC_ROLE_COOKIE)
                .value("")
                .path("/")
                .maxAge(0)
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        NewCookie clearState = new NewCookie.Builder(OIDC_STATE_COOKIE)
                .value("")
                .path("/")
                .maxAge(0)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        return Response.ok().cookie(expired, clearRole, clearState).build();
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
        if (info != null && info.contains("email_verified")) {
            Boolean verified = info.getBoolean("email_verified");
            if (Boolean.FALSE.equals(verified)) {
                return Response.seeOther(URI.create("/?authError=oidc_email_unverified")).build();
            }
        }
        try {
            AuthResponse res = authService.loginWithOidc(
                    new OidcLoginRequest(provider, email, name, subject, requestedRole.name(), picture));
            NewCookie cookie = new NewCookie.Builder(cookieName)
                    .value(res.token())
                    .path("/")
                    .httpOnly(true)
                    .secure(cookieSecure)
                    .sameSite(NewCookie.SameSite.LAX)
                    .build();
            NewCookie clearRoleCookie = new NewCookie.Builder(OIDC_ROLE_COOKIE)
                    .value("")
                    .path("/")
                    .maxAge(0)
                    .secure(cookieSecure)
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

    private static boolean isBrowserWebClient(String clientType, String secFetchMode) {
        if (clientType != null && "web".equalsIgnoreCase(clientType.trim())) {
            return true;
        }
        return secFetchMode != null && !secFetchMode.isBlank();
    }

    private Response okWithSessionCookie(AuthResponse res, boolean omitBodyToken) {
        NewCookie cookie = new NewCookie.Builder(cookieName)
                .value(res.token())
                .path("/")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(NewCookie.SameSite.LAX)
                .build();
        AuthResponse body = omitBodyToken ? new AuthResponse(null, res.user()) : res;
        return Response.ok(body)
                .cookie(cookie)
                .header("Cache-Control", "no-store")
                .header("Pragma", "no-cache")
                .build();
    }
}
