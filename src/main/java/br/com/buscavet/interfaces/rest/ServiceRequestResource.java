package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.CareLifecycleDtos.AcceptCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.AvailabilityResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CalendarPeriodAvailabilityResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestDetailResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ChatMessageResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ChatMessagesPageResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.CompleteCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreateCareRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreatePriceAdjustmentRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.CreateReviewRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.PriceAdjustmentResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.PriceAdjustmentsResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReasonPayload;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReviewResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ScheduleOccurrenceResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.SendChatMessageRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.StartTravelRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.TravelSessionResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.UpdateTravelEtaRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.UpdateTravelLocationRequest;
import br.com.buscavet.application.service.ServiceChatService;
import br.com.buscavet.application.service.ServiceRequestLifecycleService;
import br.com.buscavet.application.service.ServiceRequestPriceAdjustmentService;
import br.com.buscavet.application.service.ServiceReviewService;
import br.com.buscavet.application.service.ServiceTravelService;
import br.com.buscavet.application.service.SessionAuthenticationService;
import br.com.buscavet.domain.model.enums.AccountRole;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;
import java.util.Map;

@Path("/api/service-requests")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Atendimentos", description = "Chamados, agendamentos, deslocamento, chat e avaliações")
public class ServiceRequestResource {

    private final ServiceRequestLifecycleService lifecycleService;
    private final ServiceRequestPriceAdjustmentService priceAdjustmentService;
    private final ServiceTravelService travelService;
    private final ServiceChatService chatService;
    private final ServiceReviewService reviewService;
    private final SessionAuthenticationService sessionAuth;

    @Inject
    public ServiceRequestResource(
            ServiceRequestLifecycleService lifecycleService,
            ServiceRequestPriceAdjustmentService priceAdjustmentService,
            ServiceTravelService travelService,
            ServiceChatService chatService,
            ServiceReviewService reviewService,
            SessionAuthenticationService sessionAuth) {
        this.lifecycleService = lifecycleService;
        this.priceAdjustmentService = priceAdjustmentService;
        this.travelService = travelService;
        this.chatService = chatService;
        this.reviewService = reviewService;
        this.sessionAuth = sessionAuth;
    }

    @GET
    @Path("/availability")
    @Operation(summary = "Consultar horários disponíveis na agenda do veterinário para uma data")
    public AvailabilityResponse availability(
            @QueryParam("vetProfileId") Long vetProfileId,
            @QueryParam("date") String date,
            @QueryParam("modality") String modality) {
        if (vetProfileId == null) {
            throw new BadRequestException("vetProfileId é obrigatório.");
        }
        return lifecycleService.getAvailability(vetProfileId, date, modality);
    }

    @GET
    @Path("/calendar/availability")
    @Operation(summary = "Consultar disponibilidade por período (calendário mensal/semanal) de um veterinário")
    public CalendarPeriodAvailabilityResponse calendarAvailability(
            @QueryParam("vetProfileId") Long vetProfileId,
            @QueryParam("from") String from,
            @QueryParam("to") String to,
            @QueryParam("modality") String modality) {
        if (vetProfileId == null) {
            throw new BadRequestException("vetProfileId é obrigatório.");
        }
        return lifecycleService.getCalendarAvailability(vetProfileId, from, to, modality);
    }

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Criar chamado de atendimento veterinário (Tutor)")
    public Response create(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            CreateCareRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.TUTOR);
        CareRequestDetailResponse created = lifecycleService.createRequest(accountId, payload);
        return Response.status(Response.Status.CREATED).entity(created).build();
    }

    @GET
    @Path("/{id}")
    @Operation(summary = "Consultar detalhes completos de um atendimento (Tutor ou Veterinário participante)")
    public CareRequestDetailResponse getDetail(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        return lifecycleService.getRequestDetail(accountId, id);
    }

    @PATCH
    @Path("/{id}/accept")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Aceitar chamado e confirmar agendamento (Veterinário)")
    public CareRequestDetailResponse accept(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            AcceptCareRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return lifecycleService.acceptRequest(accountId, id, payload);
    }

    @PATCH
    @Path("/{id}/decline")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Desistir de agendamento aceito dentro da janela de desistência (Veterinário)")
    public CareRequestDetailResponse decline(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            ReasonPayload payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return lifecycleService.declineRequest(accountId, id, payload != null ? payload.reason() : null);
    }

    @GET
    @Path("/{id}/occurrences")
    @Operation(summary = "Consultar ocorrências registradas (recusas, desistências, cancelamentos) do atendimento")
    public List<ScheduleOccurrenceResponse> listOccurrences(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        return lifecycleService.listOccurrencesForRequest(accountId, id);
    }

    @PATCH
    @Path("/{id}/reject")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Recusar chamado (Veterinário)")
    public CareRequestDetailResponse reject(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            ReasonPayload payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return lifecycleService.rejectRequest(accountId, id, payload != null ? payload.reason() : null);
    }

    @PATCH
    @Path("/{id}/cancel")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Cancelar chamado ou atendimento (Tutor ou Veterinário participante)")
    public CareRequestDetailResponse cancel(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            ReasonPayload payload) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        return lifecycleService.cancelRequest(accountId, id, payload != null ? payload.reason() : null);
    }

    @PATCH
    @Path("/{id}/start")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Iniciar atendimento (Veterinário)")
    public CareRequestDetailResponse start(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            ReasonPayload payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return lifecycleService.startCare(accountId, id, payload != null ? payload.reason() : null);
    }

    @PATCH
    @Path("/{id}/complete")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Concluir atendimento (Veterinário)")
    public CareRequestDetailResponse complete(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            CompleteCareRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return lifecycleService.completeCare(accountId, id, payload);
    }

    @PATCH
    @Path("/{id}/no-show")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Registrar ausência (Veterinário)")
    public CareRequestDetailResponse noShow(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            ReasonPayload payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return lifecycleService.markNoShow(accountId, id, payload != null ? payload.reason() : null);
    }

    // ---- Chat por atendimento ----
    @GET
    @Path("/{id}/messages")
    @Operation(summary = "Listar mensagens da conversa do atendimento (com suporte a polling incremental via afterId)")
    public ChatMessagesPageResponse listMessages(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            @QueryParam("afterId") Long afterId,
            @QueryParam("limit") @DefaultValue("50") int limit) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        return chatService.listMessages(accountId, id, afterId, limit);
    }

    @POST
    @Path("/{id}/messages")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Enviar mensagem no chat do atendimento")
    public Response sendMessage(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            SendChatMessageRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        ChatMessageResponse saved = chatService.sendMessage(accountId, id, payload);
        return Response.status(Response.Status.CREATED).entity(saved).build();
    }

    @PATCH
    @Path("/{id}/messages/read")
    @Operation(summary = "Marcar mensagens recebidas como lidas")
    public Map<String, Object> markMessagesRead(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        int updated = chatService.markRead(accountId, id);
        return Map.of("markedRead", updated);
    }

    // ---- Deslocamento domiciliar ----
    @GET
    @Path("/{id}/travel")
    @Operation(summary = "Consultar situação e estimativa do deslocamento domiciliar")
    public Response getTravel(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        return travelService.getTravelForParticipant(accountId, id)
                .map(Response::ok)
                .orElseGet(() -> Response.status(Response.Status.NOT_FOUND))
                .build();
    }

    @POST
    @Path("/{id}/travel/start")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Iniciar deslocamento domiciliar (Veterinário)")
    public TravelSessionResponse startTravel(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            StartTravelRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return travelService.startTravel(accountId, id, payload);
    }

    @PATCH
    @Path("/{id}/travel/location")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Atualizar localização do veterinário durante o trajeto domiciliar")
    public TravelSessionResponse updateTravelLocation(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            UpdateTravelLocationRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return travelService.updateLocation(accountId, id, payload);
    }

    @PATCH
    @Path("/{id}/travel/eta")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Atualizar previsão de chegada (Veterinário)")
    public TravelSessionResponse updateTravelEta(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            UpdateTravelEtaRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return travelService.updateEta(accountId, id, payload);
    }

    @PATCH
    @Path("/{id}/travel/arrived")
    @Operation(summary = "Informar chegada ao endereço do atendimento e encerrar compartilhamento de posição")
    public TravelSessionResponse markArrived(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return travelService.markArrived(accountId, id);
    }

    @PATCH
    @Path("/{id}/travel/stop")
    @Operation(summary = "Interromper compartilhamento de localização (Veterinário)")
    public TravelSessionResponse stopTravelSharing(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        return travelService.stopSharing(accountId, id);
    }

    // ---- Acréscimos de valores durante o atendimento ----
    @GET
    @Path("/{id}/price-adjustments")
    @Operation(summary = "Listar solicitações de acréscimo e resumo financeiro do atendimento")
    public PriceAdjustmentsResponse listPriceAdjustments(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        return priceAdjustmentService.listForParticipant(accountId, id);
    }

    @POST
    @Path("/{id}/price-adjustments")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Solicitar acréscimo de valor durante o atendimento (Veterinário)")
    public Response requestPriceAdjustment(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            CreatePriceAdjustmentRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.VETERINARIAN);
        PriceAdjustmentResponse created = priceAdjustmentService.requestAdjustment(accountId, id, payload);
        return Response.status(Response.Status.CREATED).entity(created).build();
    }

    @PATCH
    @Path("/{id}/price-adjustments/{adjustmentId}/approve")
    @Operation(summary = "Aprovar acréscimo de valor solicitado (Tutor)")
    public PriceAdjustmentResponse approvePriceAdjustment(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            @PathParam("adjustmentId") long adjustmentId) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.TUTOR);
        return priceAdjustmentService.approveAdjustment(accountId, id, adjustmentId);
    }

    @PATCH
    @Path("/{id}/price-adjustments/{adjustmentId}/reject")
    @Operation(summary = "Recusar acréscimo de valor solicitado (Tutor)")
    public PriceAdjustmentResponse rejectPriceAdjustment(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            @PathParam("adjustmentId") long adjustmentId) {
        Long accountId = requireAccount(authorization, cookieToken, AccountRole.TUTOR);
        return priceAdjustmentService.rejectAdjustment(accountId, id, adjustmentId);
    }

    // ---- Avaliações bilaterais ----
    @POST
    @Path("/{id}/reviews")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Enviar avaliação bilateral após conclusão do atendimento")
    public Response submitReview(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long id,
            CreateReviewRequest payload) {
        Long accountId = requireAccount(authorization, cookieToken, null);
        ReviewResponse saved = reviewService.submitReview(accountId, id, payload);
        return Response.status(Response.Status.CREATED).entity(saved).build();
    }

    private Long requireAccount(String authorization, String cookieToken, AccountRole requiredRole) {
        return sessionAuth.requireAccountId(authorization, cookieToken, requiredRole);
    }
}
