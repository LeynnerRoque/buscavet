package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.VetCreateRequest;
import br.com.buscavet.application.dto.VetResponse;
import br.com.buscavet.application.service.VetService;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriInfo;
import jakarta.ws.rs.core.Context;

import java.util.List;

@Path("/api/veterinarians")
@Produces(MediaType.APPLICATION_JSON)
public class VetResource {
    private final VetService service;

    @Inject
    public VetResource(VetService service) {
        this.service = service;
    }

    @GET
    public List<VetResponse> findNearby(
            @QueryParam("lat") Double latitude,
            @QueryParam("lng") Double longitude,
            @QueryParam("radiusKm") Double radiusKm) {
        if ((latitude == null) != (longitude == null)) {
            throw new jakarta.ws.rs.BadRequestException("lat and lng must be provided together");
        }
        if (radiusKm != null && (!Double.isFinite(radiusKm) || radiusKm <= 0)) {
            throw new jakarta.ws.rs.BadRequestException("radiusKm must be a positive number");
        }
        return service.findNearby(latitude, longitude, radiusKm);
    }

    @GET
    @Path("/{id}")
    public VetResponse findById(@PathParam("id") long id) {
        return service.findById(id)
                .orElseThrow(() -> new jakarta.ws.rs.NotFoundException("Veterinarian not found"));
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    public Response create(VetCreateRequest request, @Context UriInfo uriInfo) {
        VetResponse created = service.create(request);
        return Response.created(uriInfo.getAbsolutePathBuilder().path(created.id().toString()).build())
                .entity(created)
                .build();
    }
}
