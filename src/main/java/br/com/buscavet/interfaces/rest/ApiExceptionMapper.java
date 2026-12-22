package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.exception.GeocodingTimeoutException;
import br.com.buscavet.application.exception.GeocodingUnavailableException;
import br.com.buscavet.application.exception.LocationNotFoundException;
import br.com.buscavet.application.exception.RateLimitExceededException;
import br.com.buscavet.application.exception.VetAlreadyExistsException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import lombok.extern.slf4j.Slf4j;

@Provider
@Slf4j
public class ApiExceptionMapper implements ExceptionMapper<RuntimeException> {
    @Override
    public Response toResponse(RuntimeException exception) {
        if (exception instanceof RateLimitExceededException rateLimitEx) {
            return Response.status(Response.Status.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(rateLimitEx.getRetryAfterSeconds()))
                    .type(MediaType.APPLICATION_JSON)
                    .entity(new ApiError(rateLimitEx.getMessage()))
                    .build();
        }
        if (exception instanceof WebApplicationException webApplicationException) {
            Response original = webApplicationException.getResponse();
            if (original.hasEntity()) {
                return original;
            }
            String message = exception.getMessage() != null && !exception.getMessage().isBlank()
                    ? exception.getMessage()
                    : original.getStatusInfo().getReasonPhrase();
            return Response.status(original.getStatus())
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
        log.error("Unhandled API exception: {}", exception.getMessage(), exception);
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
