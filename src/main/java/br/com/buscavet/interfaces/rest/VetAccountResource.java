package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.VetProfileDtos.CreateServiceRequestPayload;
import br.com.buscavet.application.dto.VetProfileDtos.PublicVetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.ServiceRequestResponse;
import br.com.buscavet.application.dto.VetProfileDtos.UpdateServiceRequestStatusPayload;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileUpsertRequest;
import br.com.buscavet.application.service.AuthContextService;
import br.com.buscavet.application.service.VetAccountManagementService;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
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

@Path("/api/vet-portal")
@Produces(MediaType.APPLICATION_JSON)
public class VetAccountResource {
    private final VetAccountManagementService service;
    private final AuthContextService authContext;

    @Inject
    public VetAccountResource(VetAccountManagementService service, AuthContextService authContext) {
        this.service = service;
        this.authContext = authContext;
    }

    @GET
    @Path("/public/profiles")
    public List<PublicVetProfileResponse> publicProfiles(
            @QueryParam("lat") Double lat,
            @QueryParam("lng") Double lng,
            @QueryParam("radiusKm") Double radiusKm,
            @QueryParam("page") Integer page,
            @QueryParam("size") Integer size) {
        return service.findPublicProfiles(lat, lng, radiusKm, page, size);
    }

    @GET
    @Path("/public/profiles/{id}")
    public PublicVetProfileResponse publicProfileById(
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
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken) {
        Long accountId = authContext.requireAccountId(authorization, cookieToken);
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
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken,
            VetProfileUpsertRequest request) {
        Long accountId = authContext.requireAccountId(authorization, cookieToken);
        return service.upsertMyProfile(accountId, request);
    }

    @DELETE
    @Path("/me/profile")
    public Response deleteMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken) {
        Long accountId = authContext.requireAccountId(authorization, cookieToken);
        if (!service.deleteMyProfile(accountId)) {
            throw new NotFoundException("Perfil não encontrado");
        }
        return Response.noContent().build();
    }

    @GET
    @Path("/me/service-requests")
    public List<ServiceRequestResponse> myServiceRequests(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken) {
        Long accountId = authContext.requireAccountId(authorization, cookieToken);
        return service.listMyServiceRequests(accountId);
    }

    @PATCH
    @Path("/me/service-requests/{requestId}/status")
    @Consumes(MediaType.APPLICATION_JSON)
    public ServiceRequestResponse updateStatus(
            @HeaderParam("Authorization") String authorization,
            @CookieParam(AuthResource.SESSION_COOKIE_NAME) String cookieToken,
            @PathParam("requestId") long requestId,
            UpdateServiceRequestStatusPayload body) {
        Long accountId = authContext.requireAccountId(authorization, cookieToken);
        if (body == null || body.status() == null || body.status().isBlank()) {
            throw new BadRequestException("Campo status é obrigatório");
        }
        return service.updateServiceRequestStatus(accountId, requestId, body.status());
    }
}
