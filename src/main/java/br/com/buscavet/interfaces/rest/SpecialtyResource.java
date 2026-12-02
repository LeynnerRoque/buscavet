package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.SpecialtyResponse;
import br.com.buscavet.application.service.VetService;
import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

@Path("/api/specialties")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Especialidades", description = "Especialidades disponíveis para cadastro")
public class SpecialtyResource {
    private final VetService service;

    @Inject
    public SpecialtyResource(VetService service) {
        this.service = service;
    }

    @GET
    @Operation(summary = "Listar especialidades disponíveis")
    public List<SpecialtyResponse> list() {
        return service.listSpecialties();
    }
}
