package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.EstablishmentFilterCriteria;
import br.com.buscavet.application.dto.VeterinaryEstablishmentResponse;
import br.com.buscavet.application.exception.RateLimitExceededException;
import br.com.buscavet.application.service.SessionAuthenticationService;
import br.com.buscavet.application.service.VeterinaryEstablishmentService;
import br.com.buscavet.domain.model.templates.GeoBounds;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import lombok.extern.slf4j.Slf4j;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

@Path("/api/establishments")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Estabelecimentos Veterinários", description = "Descoberta e busca por proximidade de clínicas, hospitais e consultórios veterinários reais")
@Slf4j
public class VeterinaryEstablishmentResource {
    public static final String SYNC_HEADER = "X-BuscaVet-Sync";
    public static final String ADMIN_TOKEN_HEADER = "X-Admin-Token";
    private static final int MIN_ADMIN_TOKEN_BYTES = 32;

    private final VeterinaryEstablishmentService service;
    private final SessionAuthenticationService sessionAuth;
    private final boolean reloadEnabled;
    private final String configuredAdminToken;
    private final long reloadCooldownSeconds;

    private final AtomicBoolean reloadInProgress = new AtomicBoolean(false);
    private final AtomicReference<Instant> lastReloadCompletedAt = new AtomicReference<>(null);

    @Inject
    public VeterinaryEstablishmentResource(
            VeterinaryEstablishmentService service,
            SessionAuthenticationService sessionAuth,
            @ConfigProperty(name = "buscavet.admin.reload-enabled", defaultValue = "false") boolean reloadEnabled,
            @ConfigProperty(name = "buscavet.admin.reload-token") Optional<String> configuredAdminToken,
            @ConfigProperty(name = "buscavet.admin.reload-cooldown-seconds", defaultValue = "60") long reloadCooldownSeconds) {
        this.service = service;
        this.sessionAuth = sessionAuth;
        this.reloadEnabled = reloadEnabled;
        this.configuredAdminToken = configuredAdminToken.map(String::trim).orElse("");
        this.reloadCooldownSeconds = Math.max(1L, reloadCooldownSeconds);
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
    @Operation(summary = "Recarregar de forma controlada a base nacional CSV em memória (restrito a operação administrativa)")
    public VeterinaryEstablishmentService.DatasetStatus reload(
            @HeaderParam(ADMIN_TOKEN_HEADER) String adminToken,
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        boolean hasAdminToken = adminToken != null && !adminToken.isBlank();
        if (!hasAdminToken) {
            boolean hasUserSession = sessionAuth.resolveSession(authorization, cookieToken).isPresent();
            if (!hasUserSession) {
                log.warn("ADMIN_RELOAD_DENIED reason=unauthenticated");
                throw new NotAuthorizedException(
                        "Autenticação administrativa obrigatória para recarregar a base.",
                        Response.status(Response.Status.UNAUTHORIZED).build());
            }
            log.warn("ADMIN_RELOAD_DENIED reason=insufficient_privileges");
            throw new ForbiddenException("Operação restrita a administradores autorizados.");
        }

        if (!reloadEnabled || configuredAdminToken.getBytes(StandardCharsets.UTF_8).length < MIN_ADMIN_TOKEN_BYTES) {
            log.warn("ADMIN_RELOAD_DENIED reason=endpoint_disabled_or_unconfigured");
            throw new ForbiddenException("Recarga administrativa via API desabilitada neste ambiente.");
        }

        boolean tokenMatches = MessageDigest.isEqual(
                adminToken.trim().getBytes(StandardCharsets.UTF_8),
                configuredAdminToken.getBytes(StandardCharsets.UTF_8));
        if (!tokenMatches) {
            log.warn("ADMIN_RELOAD_DENIED reason=invalid_admin_token");
            throw new ForbiddenException("Credencial administrativa inválida.");
        }

        Instant lastDone = lastReloadCompletedAt.get();
        Instant now = Instant.now();
        if (lastDone != null) {
            long elapsed = now.getEpochSecond() - lastDone.getEpochSecond();
            if (elapsed < reloadCooldownSeconds) {
                long retryAfter = Math.max(1L, reloadCooldownSeconds - elapsed);
                log.warn("ADMIN_RELOAD_THROTTLED retryAfterSeconds={}", retryAfter);
                throw new RateLimitExceededException(
                        "Recarga executada recentemente. Aguarde antes de acionar novamente.",
                        retryAfter);
            }
        }

        if (!reloadInProgress.compareAndSet(false, true)) {
            log.warn("ADMIN_RELOAD_CONFLICT reason=already_in_progress");
            throw new ClientErrorException("Já existe uma recarga da base em andamento.", Response.Status.CONFLICT);
        }

        try {
            log.info("ADMIN_ESTABLISHMENTS_RELOAD_STARTED");
            VeterinaryEstablishmentService.DatasetStatus status = service.reloadDataset();
            lastReloadCompletedAt.set(Instant.now());
            log.info("ADMIN_ESTABLISHMENTS_RELOAD_COMPLETED totalEstablishments={}", status.totalEstablishments());
            return status;
        } finally {
            reloadInProgress.set(false);
        }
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
