package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.VetProfileDtos.CreateServiceRequestPayload;
import br.com.buscavet.application.dto.VetProfileDtos.ServiceRequestResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileUpsertRequest;
import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.application.service.VetAccountManagementService;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;

@Path("/api/vet-portal")
@Produces(MediaType.APPLICATION_JSON)
public class VetAccountResource {
    private final VetAccountManagementService service;
    private final SessionTokenService tokenService;

    @Inject
    public VetAccountResource(VetAccountManagementService service, SessionTokenService tokenService) {
        this.service = service;
        this.tokenService = tokenService;
    }

    @GET
    @Path("/public/profiles")
    public List<VetProfileResponse> publicProfiles(
            @QueryParam("lat") Double lat,
            @QueryParam("lng") Double lng,
            @QueryParam("radiusKm") Double radiusKm) {
        return service.findPublicProfiles(lat, lng, radiusKm);
    }

    @GET
    @Path("/public/profiles/{id}")
    public VetProfileResponse publicProfileById(
            @PathParam("id") long id,
            @QueryParam("lat") Double lat,
            @QueryParam("lng") Double lng) {
        return service.findPublicProfileById(id, lat, lng)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado"));
    }

    @POST
    @Path("/public/profiles/{id}/service-requests")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response requestService(
            @PathParam("id") long vetProfileId,
            CreateServiceRequestPayload payload) {
        ServiceRequestResponse created = service.createServiceRequest(vetProfileId, payload);
        return Response.status(Response.Status.CREATED).entity(created).build();
    }

    @GET
    @Path("/me/profile")
    public Response getMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccount(authorization, cookieToken);
        return service.findMyProfile(accountId)
                .map(Response::ok)
                .orElseGet(() -> Response.status(Response.Status.NOT_FOUND))
                .build();
    }

    @PUT
    @Path("/me/profile")
    @Consumes(MediaType.APPLICATION_JSON)
    public VetProfileResponse saveMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            VetProfileUpsertRequest request) {
        Long accountId = requireAccount(authorization, cookieToken);
        return service.upsertMyProfile(accountId, request);
    }

    @DELETE
    @Path("/me/profile")
    public Response deleteMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccount(authorization, cookieToken);
        if (!service.deleteMyProfile(accountId)) {
            throw new NotFoundException("Perfil não encontrado");
        }
        return Response.noContent().build();
    }

    @GET
    @Path("/me/service-requests")
    public List<ServiceRequestResponse> myServiceRequests(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccount(authorization, cookieToken);
        return service.listMyServiceRequests(accountId);
    }

    @PATCH
    @Path("/me/service-requests/{requestId}/status")
    @Consumes(MediaType.APPLICATION_JSON)
    public ServiceRequestResponse updateStatus(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("requestId") long requestId,
            Map<String, String> body) {
        Long accountId = requireAccount(authorization, cookieToken);
        return service.updateServiceRequestStatus(accountId, requestId, body.get("status"));
    }

    private Long requireAccount(String authorization, String cookieToken) {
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