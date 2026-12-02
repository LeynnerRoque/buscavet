package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.SpecialtyResponse;
import br.com.buscavet.application.service.VetService;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import java.util.List;

@Path("/api/specialties")
@Produces(MediaType.APPLICATION_JSON)
public class SpecialtyResource {
    private final VetService service;

    @Inject
    public SpecialtyResource(VetService service) {
        this.service = service;
    }

    @GET
    public List<SpecialtyResponse> list() {
        return service.listSpecialties();
    }
}
