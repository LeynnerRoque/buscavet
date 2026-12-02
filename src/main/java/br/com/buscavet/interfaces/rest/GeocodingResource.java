package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.GeocodingResponse;
import br.com.buscavet.application.service.GeocodingService;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/api/geocoding")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Geocodificação", description = "Busca de coordenadas por cidade, bairro ou CEP")
public class GeocodingResource {
    private final GeocodingService service;

    @Inject
    public GeocodingResource(GeocodingService service) {
        this.service = service;
    }

    @GET
    @Path("/search")
    @Operation(summary = "Buscar latitude e longitude por cidade, bairro ou CEP")
    public GeocodingResponse search(@QueryParam("q") String query) {
        return service.search(query);
    }
}
