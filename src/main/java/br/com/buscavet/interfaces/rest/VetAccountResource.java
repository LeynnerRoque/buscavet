package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.CareLifecycleDtos.AcceptCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestDetailResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestSummary;
import br.com.buscavet.application.dto.CareLifecycleDtos.CompleteCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreateCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreateScheduleBlockRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.PagedCareRequestsResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReputationResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.VetCalendarResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.VetScheduleBlockResponse;
import br.com.buscavet.application.dto.VetProfileDtos.CreateServiceRequestPayload;
import br.com.buscavet.application.dto.VetProfileDtos.ServiceRequestResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileUpsertRequest;
import br.com.buscavet.application.service.ServiceRequestLifecycleService;
import br.com.buscavet.application.service.ServiceReviewService;
import br.com.buscavet.application.service.SessionAuthenticationService;
import br.com.buscavet.application.service.VetAccountManagementService;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;

@Path("/api/vet-portal")
@Produces(MediaType.APPLICATION_JSON)
public class VetAccountResource {
    private final VetAccountManagementService service;
    private final SessionAuthenticationService sessionAuth;
    private final ServiceRequestLifecycleService lifecycleService;
    private final ServiceReviewService reviewService;

    @Inject
    public VetAccountResource(
            VetAccountManagementService service,
            SessionAuthenticationService sessionAuth,
            ServiceRequestLifecycleService lifecycleService,
            ServiceReviewService reviewService) {
        this.service = service;
        this.sessionAuth = sessionAuth;
        this.lifecycleService = lifecycleService;
        this.reviewService = reviewService;
    }

    @GET
    @Path("/public/profiles")
    public List<VetProfileResponse> publicProfiles(
            @QueryParam("lat") Double lat,
            @QueryParam("lng") Double lng,
            @QueryParam("radiusKm") Double radiusKm,
            @QueryParam("specialty") String specialty,
            @QueryParam("homeService") Boolean homeService,
            @QueryParam("offset") @DefaultValue("0") int offset,
            @QueryParam("limit") @DefaultValue("50") int limit) {
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.max(1, Math.min(limit, 100));
        return service.findPublicProfiles(lat, lng, radiusKm).stream()
                .filter(p -> specialty == null || specialty.isBlank()
                        || (p.especialidades() != null && p.especialidades().stream().anyMatch(s -> s.equalsIgnoreCase(specialty.trim()))))
                .filter(p -> homeService == null || p.homeService() == homeService)
                .skip(safeOffset)
                .limit(safeLimit)
                .toList();
    }

    @GET
    @Path("/public/profiles/{id}")
    public VetProfileResponse publicProfileById(
            @PathParam("id") long id,
            @QueryParam("lat") Double lat,
            @QueryParam("lng") Double lng) {
        return service.findPublicProfileById(id, lat, lng)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado"));
    }

    @GET
    @Path("/public/profiles/{id}/reviews")
    public ReputationResponse publicProfileReviews(@PathParam("id") long id) {
        return reviewService.getPublicVetProfileReviews(id);
    }

    @POST
    @Path("/public/profiles/{id}/service-requests")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response requestService(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long vetProfileId,
            CreateServiceRequestPayload payload) {
        Long tutorAccountId = sessionAuth.requireAccountId(authorization, cookieToken, AccountRole.TUTOR);
        if (payload == null || payload.petName() == null || payload.petName().isBlank()) {
            throw new BadRequestException("Nome do pet é obrigatório.");
        }
        String serviceType = payload.serviceType() != null && !payload.serviceType().isBlank()
                ? payload.serviceType().trim()
                : null;
        String notes = payload.notes() != null ? payload.notes().trim() : "";
        String reason = !notes.isBlank()
                ? notes
                : (serviceType != null ? "Solicitação de " + serviceType : "Solicitação de atendimento");
        CreateCareRequest mapped = new CreateCareRequest(
                vetProfileId,
                null,
                payload.petName().trim(),
                payload.petSpecies() != null && !payload.petSpecies().isBlank() ? payload.petSpecies().trim() : "OTHER",
                serviceType,
                "CLINIC",
                "IMMEDIATE",
                null,
                null,
                reason,
                notes,
                payload.insuranceName(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
        CareRequestDetailResponse created = lifecycleService.createRequest(tutorAccountId, mapped);
        return Response.status(Response.Status.CREATED)
                .entity(toLegacyServiceRequestResponse(created.request()))
                .build();
    }

    @GET
    @Path("/me/profile")
    public Response getMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccount(authorization, cookieToken);
        return service.findMyProfile(accountId)
                .map(Response::ok)
                .orElseGet(() -> Response.status(Response.Status.NOT_FOUND))
                .build();
    }

    @PUT
    @Path("/me/profile")
    @Consumes(MediaType.APPLICATION_JSON)
    public VetProfileResponse saveMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            VetProfileUpsertRequest request) {
        Long accountId = requireAccount(authorization, cookieToken);
        return service.upsertMyProfile(accountId, request);
    }

    @DELETE
    @Path("/me/profile")
    public Response deleteMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccount(authorization, cookieToken);
        if (!service.deleteMyProfile(accountId)) {
            throw new NotFoundException("Perfil não encontrado");
        }
        return Response.noContent().build();
    }

    @GET
    @Path("/me/service-requests")
    public List<ServiceRequestResponse> myServiceRequests(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccount(authorization, cookieToken);
        return service.listMyServiceRequests(accountId);
    }

    @PATCH
    @Path("/me/service-requests/{requestId}/status")
    @Consumes(MediaType.APPLICATION_JSON)
    public ServiceRequestResponse updateStatus(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("requestId") long requestId,
            Map<String, String> body) {
        Long accountId = requireAccount(authorization, cookieToken);
        if (body == null) {
            throw new BadRequestException("O campo status é obrigatório.");
        }
        String rawStatus = body.get("status");
        if (rawStatus == null || rawStatus.isBlank()) {
            throw new BadRequestException("O campo status é obrigatório.");
        }
        ServiceRequestStatus target;
        try {
            target = ServiceRequestStatus.fromStringOrLegacy(rawStatus);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Status inválido.");
        }
        String note = body.get("reason") != null ? body.get("reason") : body.get("note");
        CareRequestDetailResponse updated = switch (target) {
            case ACCEPTED, SCHEDULED -> lifecycleService.acceptRequest(
                    accountId,
                    requestId,
                    new AcceptCareRequest(body.get("scheduledAt"), null, note));
            case DECLINED -> lifecycleService.declineRequest(accountId, requestId, note);
            case REJECTED -> lifecycleService.rejectRequest(accountId, requestId, note);
            case IN_PROGRESS -> lifecycleService.startCare(accountId, requestId, note);
            case COMPLETED -> lifecycleService.completeCare(
                    accountId,
                    requestId,
                    new CompleteCareRequest(null, note));
            case CANCELLED -> lifecycleService.cancelRequest(accountId, requestId, note);
            case NO_SHOW -> lifecycleService.markNoShow(accountId, requestId, note);
            case PENDING, CONFIRMED, EXPIRED -> throw new ClientErrorException(
                    "Transição direta para o status " + target.name() + " não é permitida.",
                    Response.Status.CONFLICT);
        };
        return toLegacyServiceRequestResponse(updated.request());
    }

    @GET
    @Path("/me/requests")
    public PagedCareRequestsResponse listMyCareRequests(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @QueryParam("bucket") @DefaultValue("all") String bucket,
            @QueryParam("modality") String modality,
            @QueryParam("period") @DefaultValue("all") String period,
            @QueryParam("specialty") String specialty,
            @QueryParam("status") String status,
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("size") @DefaultValue("20") int size) {
        Long accountId = requireAccount(authorization, cookieToken);
        return lifecycleService.listVetRequests(accountId, bucket, modality, period, specialty, status, page, size);
    }

    @GET
    @Path("/me/requests/{requestId}")
    public CareRequestDetailResponse getMyCareRequestDetail(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("requestId") long requestId) {
        Long accountId = requireAccount(authorization, cookieToken);
        return lifecycleService.getRequestDetail(accountId, requestId);
    }

    @GET
    @Path("/me/calendar")
    public VetCalendarResponse getMyCalendar(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @QueryParam("from") String from,
            @QueryParam("to") String to) {
        Long accountId = requireAccount(authorization, cookieToken);
        return lifecycleService.getVetCalendar(accountId, from, to);
    }

    @GET
    @Path("/me/schedule-blocks")
    public List<VetScheduleBlockResponse> listMyScheduleBlocks(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @QueryParam("from") String from,
            @QueryParam("to") String to) {
        Long accountId = requireAccount(authorization, cookieToken);
        return lifecycleService.listScheduleBlocks(accountId, from, to);
    }

    @POST
    @Path("/me/schedule-blocks")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response createMyScheduleBlock(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            CreateScheduleBlockRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken);
        VetScheduleBlockResponse created = lifecycleService.createScheduleBlock(accountId, payload);
        return Response.status(Response.Status.CREATED).entity(created).build();
    }

    @DELETE
    @Path("/me/schedule-blocks/{blockId}")
    public Response deleteMyScheduleBlock(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("blockId") long blockId) {
        Long accountId = requireAccount(authorization, cookieToken);
        lifecycleService.deleteScheduleBlock(accountId, blockId);
        return Response.noContent().build();
    }

    @GET
    @Path("/me/reviews")
    public ReputationResponse getMyReviews(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireAccount(authorization, cookieToken);
        return reviewService.getReputationForTarget(accountId, AccountRole.VETERINARIAN);
    }

    private Long requireAccount(String authorization, String cookieToken) {
        return sessionAuth.requireAccountId(authorization, cookieToken, AccountRole.VETERINARIAN);
    }

    private static ServiceRequestResponse toLegacyServiceRequestResponse(CareRequestSummary summary) {
        return new ServiceRequestResponse(
                summary.id(),
                summary.vetProfileId(),
                summary.tutorName(),
                summary.petName(),
                summary.petSpecies(),
                summary.specialty(),
                summary.insuranceName(),
                summary.notes(),
                summary.status(),
                summary.requestedAt()
        );
    }
}