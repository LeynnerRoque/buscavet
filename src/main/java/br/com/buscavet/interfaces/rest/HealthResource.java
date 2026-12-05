package br.com.buscavet.interfaces.rest;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

@Path("/api/health")
@Tag(name = "Health Application", description = "Informações sobre a saúde da aplicação")
public class HealthResource {


    @GET
    @Path("/nearby")
    @Operation(summary = "Verificar a saúde da aplicação")
    public Response health() {
        return Response.ok("Health check successful").build();
    }
}
