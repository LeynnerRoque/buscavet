package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.VetCreateRequest;
import br.com.buscavet.application.dto.VetResponse;
import br.com.buscavet.application.service.VetService;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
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
@Tag(name = "Veterinários", description = "Consulta e gerenciamento de veterinários")
public class VetResource {
    private final VetService service;

    @Inject
    public VetResource(VetService service) {
        this.service = service;
    }

    @GET
    @Operation(summary = "Listar veterinários próximos ou todos os cadastrados")
    public List<VetResponse> findNearby(
            @QueryParam("lat") Double latitude,
            @QueryParam("lng") Double longitude,
            @QueryParam("radiusKm") Double radiusKm) {
        if ((latitude == null) != (longitude == null)) {
            throw new BadRequestException("lat and lng must be provided together");
        }
        if (radiusKm != null && (!Double.isFinite(radiusKm) || radiusKm <= 0)) {
            throw new BadRequestException("radiusKm must be a positive number");
        }
        return service.findNearby(latitude, longitude, radiusKm);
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
    @Operation(summary = "Cadastrar novo veterinário")
    public Response create(VetCreateRequest request, @Context UriInfo uriInfo) {
        VetResponse created = service.create(request);
        return Response.created(uriInfo.getAbsolutePathBuilder().path(created.id().toString()).build())
                .entity(created)
                .build();
    }

    @PUT
    @Path("/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Atualizar dados de um veterinário existente")
    public VetResponse update(@PathParam("id") long id, VetCreateRequest request) {
        return service.update(id, request)
                .orElseThrow(() -> new NotFoundException("Veterinarian not found"));
    }

    @DELETE
    @Path("/{id}")
    @Operation(summary = "Remover veterinário por ID")
    public Response delete(@PathParam("id") long id) {
        if (!service.delete(id)) {
            throw new NotFoundException("Veterinarian not found");
        }
        return Response.noContent().build();
    }
}
