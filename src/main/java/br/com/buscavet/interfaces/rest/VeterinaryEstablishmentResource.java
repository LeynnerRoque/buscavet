package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.EstablishmentFilterCriteria;
import br.com.buscavet.application.dto.VeterinaryEstablishmentResponse;
import br.com.buscavet.application.service.VeterinaryEstablishmentService;
import br.com.buscavet.domain.model.templates.GeoBounds;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.Locale;

@Path("/api/establishments")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Estabelecimentos Veterinários", description = "Descoberta e busca por proximidade de clínicas, hospitais e consultórios veterinários reais")
public class VeterinaryEstablishmentResource {
    public static final String SYNC_HEADER = "X-BuscaVet-Sync";

    private final VeterinaryEstablishmentService service;

    @Inject
    public VeterinaryEstablishmentResource(VeterinaryEstablishmentService service) {
        this.service = service;
    }

    @GET
    @Path("/nearby")
    @Operation(summary = "Buscar estabelecimentos veterinários próximos a uma coordenada")
    public Response findNearby(
            @QueryParam("lat") Double latitude,
            @QueryParam("lng") Double longitude,
            @QueryParam("radiusKm") Double radiusKm,
            @QueryParam("hours") String hours,
            @QueryParam("types") String types,
            @QueryParam("wildAnimals") @DefaultValue("false") boolean wildAnimals,
            @QueryParam("exoticAnimals") @DefaultValue("false") boolean exoticAnimals,
            @QueryParam("emergency") @DefaultValue("false") boolean emergency,
            @QueryParam("surgery") @DefaultValue("false") boolean surgery,
            @QueryParam("hospitalization") @DefaultValue("false") boolean hospitalization,
            @QueryParam("autoDiscover") @DefaultValue("true") boolean autoDiscover) {
        if (latitude == null || longitude == null) {
            throw new BadRequestException("lat and lng query parameters are required");
        }
        EstablishmentFilterCriteria filters = buildFilters(
                hours, types, wildAnimals, exoticAnimals, emergency, surgery, hospitalization);
        VeterinaryEstablishmentService.QueryResult result =
                service.findNearby(latitude, longitude, radiusKm, filters, autoDiscover);
        return Response.ok(result.items())
                .header(SYNC_HEADER, result.syncState().name().toLowerCase(Locale.ROOT))
                .build();
    }

    @GET
    @Path("/bounds")
    @Operation(summary = "Buscar estabelecimentos veterinários na área visível do mapa (viewport)")
    public Response findByBounds(
            @QueryParam("south") Double south,
            @QueryParam("west") Double west,
            @QueryParam("north") Double north,
            @QueryParam("east") Double east,
            @QueryParam("lat") Double referenceLat,
            @QueryParam("lng") Double referenceLng,
            @QueryParam("hours") String hours,
            @QueryParam("types") String types,
            @QueryParam("wildAnimals") @DefaultValue("false") boolean wildAnimals,
            @QueryParam("exoticAnimals") @DefaultValue("false") boolean exoticAnimals,
            @QueryParam("emergency") @DefaultValue("false") boolean emergency,
            @QueryParam("surgery") @DefaultValue("false") boolean surgery,
            @QueryParam("hospitalization") @DefaultValue("false") boolean hospitalization,
            @QueryParam("autoDiscover") @DefaultValue("true") boolean autoDiscover) {
        if (south == null || west == null || north == null || east == null) {
            throw new BadRequestException("south, west, north and east query parameters are required");
        }
        GeoBounds bounds = new GeoBounds(south, west, north, east);
        EstablishmentFilterCriteria filters = buildFilters(
                hours, types, wildAnimals, exoticAnimals, emergency, surgery, hospitalization);
        VeterinaryEstablishmentService.QueryResult result =
                service.findByBounds(bounds, referenceLat, referenceLng, filters, autoDiscover);
        return Response.ok(result.items())
                .header(SYNC_HEADER, result.syncState().name().toLowerCase(Locale.ROOT))
                .build();
    }

    @GET
    @Path("/status")
    @Operation(summary = "Consultar status e cobertura da base nacional carregada em memória")
    public VeterinaryEstablishmentService.DatasetStatus status() {
        return service.getDatasetStatus();
    }

    @POST
    @Path("/reload")
    @Operation(summary = "Recarregar de forma controlada a base nacional CSV em memória")
    public VeterinaryEstablishmentService.DatasetStatus reload() {
        return service.reloadDataset();
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Consultar ficha completa de um estabelecimento veterinário")
    public VeterinaryEstablishmentResponse findById(
            @PathParam("id") long id,
            @QueryParam("lat") Double referenceLat,
            @QueryParam("lng") Double referenceLng) {
        return service.findById(id, referenceLat, referenceLng)
                .orElseThrow(() -> new NotFoundException("Veterinary establishment not found"));
    }

    private EstablishmentFilterCriteria buildFilters(
            String hours,
            String types,
            boolean wildAnimals,
            boolean exoticAnimals,
            boolean emergency,
            boolean surgery,
            boolean hospitalization) {
        return new EstablishmentFilterCriteria(
                EstablishmentFilterCriteria.HoursMode.fromString(hours),
                EstablishmentFilterCriteria.parseTypes(types),
                wildAnimals,
                exoticAnimals,
                emergency,
                surgery,
                hospitalization);
    }
}
