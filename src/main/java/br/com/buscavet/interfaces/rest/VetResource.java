package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.VetCreateRequest;
import br.com.buscavet.application.dto.VetResponse;
import br.com.buscavet.application.service.AuthContextService;
import br.com.buscavet.application.service.SessionTokenService.SessionClaims;
import br.com.buscavet.application.service.VetService;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

@Path("/api/veterinarians")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Veterinários", description = "Consulta e gerenciamento autenticado de veterinários")
public class VetResource {
    private final VetService service;
    private final AuthContextService authContext;

    @Inject
    public VetResource(VetService service, AuthContextService authContext) {
        this.service = service;
        this.authContext = authContext;
    }

    @GET
    @Operation(summary = "Listar veterinários próximos ou cadastrados (com paginação)")
    public List<VetResponse> findNearby(
            @QueryParam("lat") Double latitude,
            @QueryParam("lng") Double longitude,
            @QueryParam("radiusKm") Double radiusKm,
            @QueryParam("page") Integer page,
            @QueryParam("size") Integer size) {
        if ((latitude == null) != (longitude == null)) {
            throw new BadRequestException("lat and lng must be provided together");
        }
        if (radiusKm != null && (!Double.isFinite(radiusKm) || radiusKm <= 0)) {
            throw new BadRequestException("radiusKm must be a positive number");
        }
        return service.findNearby(latitude, longitude, radiusKm, page, size);
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Buscar ficha completa do veterinário por ID")
    public VetResponse findById(@PathParam("id") long id) {
        return service.findById(id)
                .orElseThrow(() -> new NotFoundException("Veterinarian not found"));
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Cadastrar novo veterinário (requer autenticação)")
    public Response create(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken,
            VetCreateRequest request,
            @Context UriInfo uriInfo) {
        SessionClaims claims = authContext.requireAuthenticated(authorization, cookieToken);
        VetResponse created = service.create(request, claims.accountId());
        return Response.created(uriInfo.getAbsolutePathBuilder().path(created.id().toString()).build())
                .entity(created)
                .build();
    }

    @PUT
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Atualizar dados de um veterinário existente (requer autenticação e propriedade/admin)")
    public VetResponse update(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken,
            @HeaderParam("X-Admin-Token") String adminToken,
            @PathParam("id") long id,
            VetCreateRequest request) {
        boolean isAdmin = authContext.isValidAdminToken(adminToken);
        Long accountId = null;
        if (!isAdmin) {
            SessionClaims claims = authContext.requireAuthenticated(authorization, cookieToken);
            accountId = claims.accountId();
            isAdmin = "ADMIN".equalsIgnoreCase(claims.role());
        }
        return service.update(id, request, accountId, isAdmin)
                .orElseThrow(() -> new NotFoundException("Veterinarian not found"));
    }

    @DELETE
    @Path("/{id}")
    @Operation(summary = "Remover veterinário por ID (requer autenticação e propriedade/admin)")
    public Response delete(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken,
            @HeaderParam("X-Admin-Token") String adminToken,
            @PathParam("id") long id) {
        boolean isAdmin = authContext.isValidAdminToken(adminToken);
        Long accountId = null;
        if (!isAdmin) {
            SessionClaims claims = authContext.requireAuthenticated(authorization, cookieToken);
            accountId = claims.accountId();
            isAdmin = "ADMIN".equalsIgnoreCase(claims.role());
        }
        if (!service.delete(id, accountId, isAdmin)) {
            throw new NotFoundException("Veterinarian not found");
        }
        return Response.noContent().build();
    }
}
