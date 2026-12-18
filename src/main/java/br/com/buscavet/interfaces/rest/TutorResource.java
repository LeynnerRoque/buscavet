package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.dto.CareLifecycleDtos.CareRequestDetailResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.PagedCareRequestsResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReputationResponse;
import br.com.buscavet.application.dto.TutorDtos.PetResponse;
import br.com.buscavet.application.dto.TutorDtos.PetUpsertRequest;
import br.com.buscavet.application.dto.TutorDtos.TutorProfileResponse;
import br.com.buscavet.application.dto.TutorDtos.UpdateTutorProfileRequest;
import br.com.buscavet.application.service.AuthService;
import br.com.buscavet.application.service.ServiceRequestLifecycleService;
import br.com.buscavet.application.service.ServiceReviewService;
import br.com.buscavet.application.service.SessionTokenService;
import br.com.buscavet.application.service.TutorService;
import br.com.buscavet.domain.model.AccountRole;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.List;

@Path("/api/tutor")
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = "Área do Tutor", description = "Perfil do tutor e gerenciamento dos seus animais")
public class TutorResource {
    private final TutorService tutorService;
    private final SessionTokenService tokenService;
    private final AuthService authService;
    private final ServiceRequestLifecycleService lifecycleService;
    private final ServiceReviewService reviewService;

    @Inject
    public TutorResource(
            TutorService tutorService,
            SessionTokenService tokenService,
            AuthService authService,
            ServiceRequestLifecycleService lifecycleService,
            ServiceReviewService reviewService) {
        this.tutorService = tutorService;
        this.tokenService = tokenService;
        this.authService = authService;
        this.lifecycleService = lifecycleService;
        this.reviewService = reviewService;
    }

    @GET
    @Path("/me")
    @Operation(summary = "Consultar perfil do tutor autenticado")
    public TutorProfileResponse getMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        return tutorService.getMyProfile(requireAccountId(authorization, cookieToken));
    }

    @PUT
    @Path("/me")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Atualizar perfil do tutor autenticado")
    public TutorProfileResponse updateMyProfile(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            UpdateTutorProfileRequest request) {
        return tutorService.updateMyProfile(requireAccountId(authorization, cookieToken), request);
    }

    @GET
    @Path("/me/pets")
    @Operation(summary = "Listar pets cadastrados pelo tutor autenticado")
    public List<PetResponse> listMyPets(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        return tutorService.listMyPets(requireAccountId(authorization, cookieToken));
    }

    @POST
    @Path("/me/pets")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Cadastrar novo pet para o tutor autenticado")
    public Response createMyPet(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            PetUpsertRequest request) {
        PetResponse created = tutorService.createMyPet(requireAccountId(authorization, cookieToken), request);
        return Response.status(Response.Status.CREATED).entity(created).build();
    }

    @GET
    @Path("/me/pets/{id}")
    @Operation(summary = "Consultar pet específico do tutor autenticado")
    public PetResponse getMyPet(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long petId) {
        return tutorService.getMyPet(requireAccountId(authorization, cookieToken), petId);
    }

    @PUT
    @Path("/me/pets/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Atualizar dados de um pet do tutor autenticado")
    public PetResponse updateMyPet(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long petId,
            PetUpsertRequest request) {
        return tutorService.updateMyPet(requireAccountId(authorization, cookieToken), petId, request);
    }

    @DELETE
    @Path("/me/pets/{id}")
    @Operation(summary = "Excluir pet do tutor autenticado")
    public Response deleteMyPet(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long petId) {
        tutorService.deleteMyPet(requireAccountId(authorization, cookieToken), petId);
        return Response.noContent().build();
    }

    @GET
    @Path("/me/requests")
    @Operation(summary = "Listar atendimentos e chamados do tutor autenticado")
    public PagedCareRequestsResponse listMyRequests(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @QueryParam("bucket") @DefaultValue("all") String bucket,
            @QueryParam("modality") String modality,
            @QueryParam("page") @DefaultValue("0") int page,
            @QueryParam("size") @DefaultValue("20") int size) {
        Long accountId = requireTutorAccountId(authorization, cookieToken);
        return lifecycleService.listTutorRequests(accountId, bucket, modality, page, size);
    }

    @GET
    @Path("/me/requests/{id}")
    @Operation(summary = "Consultar detalhes de um atendimento do tutor autenticado")
    public CareRequestDetailResponse getMyRequestDetail(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @PathParam("id") long requestId) {
        Long accountId = requireTutorAccountId(authorization, cookieToken);
        return lifecycleService.getRequestDetail(accountId, requestId);
    }

    @GET
    @Path("/me/reviews")
    @Operation(summary = "Consultar avaliações recebidas pelo tutor autenticado")
    public ReputationResponse getMyReviews(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken) {
        Long accountId = requireTutorAccountId(authorization, cookieToken);
        return reviewService.getReputationForTarget(accountId, AccountRole.TUTOR);
    }

    private Long requireTutorAccountId(String authorization, String cookieToken) {
        Long accountId = requireAccountId(authorization, cookieToken);
        authService.requireRole(accountId, AccountRole.TUTOR);
        return accountId;
    }

    private Long requireAccountId(String authorization, String cookieToken) {
        String raw = null;
        if (authorization != null && authorization.toLowerCase().startsWith("bearer ")) {
            raw = authorization.substring(7).trim();
        } else if (cookieToken != null && !cookieToken.isBlank()) {
            raw = cookieToken.trim();
        }
        Long accountId = tokenService.verifyAndExtractAccountId(raw);
        if (accountId == null) {
            throw new NotAuthorizedException("Autenticação necessária");
        }
        return accountId;
    }
}
