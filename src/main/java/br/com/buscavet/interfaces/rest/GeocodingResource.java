package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.GeocodingResponse;
import br.com.buscavet.application.service.GeocodingService;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

@Path("/api/geocoding")
@Produces(MediaType.APPLICATION_JSON)
public class GeocodingResource {
    private final GeocodingService service;

    @Inject
    public GeocodingResource(GeocodingService service) {
        this.service = service;
    }

    @GET
    @Path("/search")
    public GeocodingResponse search(@QueryParam("q") String query) {
        return service.search(query);
    }
}
