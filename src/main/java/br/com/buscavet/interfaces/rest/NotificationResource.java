package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.CareLifecycleDtos.NotificationResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.NotificationsPageResponse;
import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.application.service.UserNotificationService;
import jakarta.inject.Inject;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.Map;

@Path("/api/notifications")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Notificações", description = "Notificações internas de chamados, deslocamento, chat e avaliações")
public class NotificationResource {

    private final UserNotificationService notificationService;
    private final SessionTokenService tokenService;

    @Inject
    public NotificationResource(UserNotificationService notificationService, SessionTokenService tokenService) {
        this.notificationService = notificationService;
        this.tokenService = tokenService;
    }

    @GET
    @Operation(summary = "Listar notificações do usuário autenticado")
    public NotificationsPageResponse list(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @QueryParam("unreadOnly") @DefaultValue("false") boolean unreadOnly,
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("size") @DefaultValue("20") int size) {
        Long accountId = requireAccountId(authorization, cookieToken);
        return notificationService.listForAccount(accountId, unreadOnly, page, size);
    }

    @PATCH
    @Path("/{id}/read")
    @Operation(summary = "Marcar uma notificação como lida")
    public NotificationResponse markRead(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccountId(authorization, cookieToken);
        return notificationService.markRead(accountId, id);
    }

    @PATCH
    @Path("/read-all")
    @Operation(summary = "Marcar todas as notificações do usuário como lidas")
    public Map<String, Object> markAllRead(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccountId(authorization, cookieToken);
        int updated = notificationService.markAllRead(accountId);
        return Map.of("markedRead", updated);
    }

    private Long requireAccountId(String authorization, String cookieToken) {
        String raw = null;
        if (authorization != null && authorization.toLowerCase().startsWith("bearer ")) {
            raw = authorization.substring(7).trim();
        } else if (cookieToken != null && !cookieToken.isBlank()) {
            raw = cookieToken.trim();
        }
        Long accountId = tokenService.verifyAndExtractAccountId(raw);
        if (accountId == null) {
            throw new NotAuthorizedException("Autenticação necessária");
        }
        return accountId;
    }
}
