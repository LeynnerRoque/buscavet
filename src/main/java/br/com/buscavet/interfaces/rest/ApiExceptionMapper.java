package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.exception.GeocodingTimeoutException;
import br.com.buscavet.application.exception.GeocodingUnavailableException;
import br.com.buscavet.application.exception.LocationNotFoundException;
import br.com.buscavet.application.exception.VetAlreadyExistsException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class ApiExceptionMapper implements ExceptionMapper<RuntimeException> {
    @Override
    public Response toResponse(RuntimeException exception) {
        if (exception instanceof WebApplicationException webEx) {
            Response original = webEx.getResponse();
            int status = original != null ? original.getStatus() : 500;
            if (original != null && original.hasEntity()) {
                return original;
            }
            String message = (status >= 500)
                    ? "An unexpected error occurred"
                    : (webEx.getMessage() != null && !webEx.getMessage().isBlank()
                            ? webEx.getMessage()
                            : Response.Status.fromStatusCode(status) != null
                                    ? Response.Status.fromStatusCode(status).getReasonPhrase()
                                    : "Request error");
            return Response.status(status)
                    .type(MediaType.APPLICATION_JSON)
                    .entity(new ApiError(message))
                    .build();
        }
        if (exception instanceof VetAlreadyExistsException) {
            return error(Response.Status.CONFLICT, exception.getMessage());
        }
        if (exception instanceof LocationNotFoundException) {
            return error(Response.Status.NOT_FOUND, exception.getMessage());
        }
        if (exception instanceof GeocodingTimeoutException) {
            return error(Response.Status.GATEWAY_TIMEOUT, exception.getMessage());
        }
        if (exception instanceof GeocodingUnavailableException) {
            return error(Response.Status.BAD_GATEWAY, exception.getMessage());
        }
        if (exception instanceof IllegalArgumentException) {
            return error(Response.Status.BAD_REQUEST, exception.getMessage());
        }
        return error(Response.Status.INTERNAL_SERVER_ERROR, "An unexpected error occurred");
    }

    private Response error(Response.Status status, String message) {
        return Response.status(status)
                .type(MediaType.APPLICATION_JSON)
                .entity(new ApiError(message))
                .build();
    }

    public record ApiError(String message) {
    }
}
