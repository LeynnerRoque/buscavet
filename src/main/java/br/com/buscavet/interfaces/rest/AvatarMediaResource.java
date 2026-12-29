package br.com.buscavet.interfaces.rest;

import br.com.buscavet.application.service.PhotoUrlValidator;
import br.com.buscavet.application.service.SessionAuthenticationService;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.templates.Pet;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.templates.TutorProfile;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.repository.PetRepository;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.TutorProfileRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.inject.Inject;
import jakarta.ws.rs.CookieParam;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.EntityTag;
import jakarta.ws.rs.core.Response;

import java.net.URI;
import java.util.Base64;
import java.util.List;
import java.util.Set;

/**
 * Serves stored avatar images (base64 data URLs) as cacheable binary HTTP responses
 * so list/detail/polling JSON payloads remain tiny (~few KB instead of multi-MB inline base64).
 */
@Path("/api/media/avatar")
public class AvatarMediaResource {

    private static final Set<String> ALLOWED_IMAGE_MIME = Set.of("image/png", "image/jpeg", "image/webp");

    private final VetProfileRepository vetProfileRepository;
    private final TutorProfileRepository tutorProfileRepository;
    private final VetAccountRepository accountRepository;
    private final PetRepository petRepository;
    private final ServiceRequestRepository requestRepository;
    private final SessionAuthenticationService sessionAuth;

    @Inject
    public AvatarMediaResource(
            VetProfileRepository vetProfileRepository,
            TutorProfileRepository tutorProfileRepository,
            VetAccountRepository accountRepository,
            PetRepository petRepository,
            ServiceRequestRepository requestRepository,
            SessionAuthenticationService sessionAuth) {
        this.vetProfileRepository = vetProfileRepository;
        this.tutorProfileRepository = tutorProfileRepository;
        this.accountRepository = accountRepository;
        this.petRepository = petRepository;
        this.requestRepository = requestRepository;
        this.sessionAuth = sessionAuth;
    }

    @GET
    @Path("/vet/{vetProfileId}")
    public Response getVetAvatar(
            @PathParam("vetProfileId") long vetProfileId,
            @HeaderParam("If-None-Match") String ifNoneMatch) {
        VetProfile profile = vetProfileRepository.findProfileById(vetProfileId)
                .orElseThrow(() -> new NotFoundException("Foto não encontrada."));
        return buildImageResponse(profile.photoUrl(), ifNoneMatch, false);
    }

    @GET
    @Path("/tutor/{tutorAccountId}")
    public Response getTutorAvatar(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @HeaderParam("If-None-Match") String ifNoneMatch,
            @PathParam("tutorAccountId") long tutorAccountId) {
        Long callerId = sessionAuth.requireAccountId(authorization, cookieToken, null);
        if (!callerId.equals(tutorAccountId) && !isVetSharingRequestWithTutor(callerId, tutorAccountId)) {
            throw new ForbiddenException("Acesso negado à imagem solicitada.");
        }
        String photo = tutorProfileRepository.findByAccountId(tutorAccountId)
                .map(TutorProfile::photoUrl)
                .filter(p -> p != null && !p.isBlank())
                .orElseGet(() -> accountRepository.findById(tutorAccountId)
                        .map(VetAccount::photoUrl)
                        .orElse(null));
        return buildImageResponse(photo, ifNoneMatch, true);
    }

    @GET
    @Path("/pet/{petId}")
    public Response getPetAvatar(
            @HeaderParam("Authorization") String authorization,
            @CookieParam("BUSCAVET_SESSION") String cookieToken,
            @HeaderParam("If-None-Match") String ifNoneMatch,
            @PathParam("petId") long petId) {
        Long callerId = sessionAuth.requireAccountId(authorization, cookieToken, null);
        Pet ownPet = petRepository.findByIdAndTutorAccountId(petId, callerId).orElse(null);
        if (ownPet != null) {
            return buildImageResponse(ownPet.photoUrl(), ifNoneMatch, true);
        }

        // Allow veterinarian only when there is an open (PENDING) or accepted service request involving this pet
        VetProfile vetProfile = vetProfileRepository.findByAccountId(callerId).orElse(null);
        if (vetProfile != null) {
            List<ServiceRequestItem> vetReqs = requestRepository.findByVetProfileId(vetProfile.id());
            for (ServiceRequestItem req : vetReqs) {
                if (req.petId() != null && req.petId().equals(petId)
                        && req.tutorAccountId() != null
                        && allowsPrivateAvatarAccess(req)) {
                    Pet sharedPet = petRepository.findByIdAndTutorAccountId(petId, req.tutorAccountId()).orElse(null);
                    if (sharedPet != null) {
                        return buildImageResponse(sharedPet.photoUrl(), ifNoneMatch, true);
                    }
                }
            }
        }
        throw new ForbiddenException("Acesso negado à imagem solicitada.");
    }

    private boolean isVetSharingRequestWithTutor(Long vetAccountId, long tutorAccountId) {
        VetProfile vetProfile = vetProfileRepository.findByAccountId(vetAccountId).orElse(null);
        if (vetProfile == null) {
            return false;
        }
        return requestRepository.findByVetProfileId(vetProfile.id()).stream()
                .anyMatch(r -> r.tutorAccountId() != null
                        && r.tutorAccountId().equals(tutorAccountId)
                        && allowsPrivateAvatarAccess(r));
    }

    private static boolean allowsPrivateAvatarAccess(ServiceRequestItem req) {
        if (req == null) {
            return false;
        }
        return req.status() == ServiceRequestStatus.PENDING || req.hasConfirmedVetAcceptance();
    }

    private Response buildImageResponse(String rawPhotoUrl, String ifNoneMatch, boolean isPrivate) {
        if (rawPhotoUrl == null || rawPhotoUrl.isBlank()) {
            throw new NotFoundException("Foto não cadastrada.");
        }
        String trimmed = rawPhotoUrl.trim();
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            if (!PhotoUrlValidator.isTrustedOidcAvatarUrl(trimmed)) {
                throw new NotFoundException("Foto externa não autorizada.");
            }
            return Response.temporaryRedirect(URI.create(trimmed))
                    .header("X-Content-Type-Options", "nosniff")
                    .header("Referrer-Policy", "no-referrer")
                    .build();
        }
        if (!trimmed.startsWith("data:")) {
            throw new NotFoundException("Foto inválida.");
        }

        int commaIdx = trimmed.indexOf(',');
        if (commaIdx < 0) {
            throw new NotFoundException("Foto inválida.");
        }
        String header = trimmed.substring(5, commaIdx);
        String base64Body = trimmed.substring(commaIdx + 1);
        if (!header.endsWith(";base64")) {
            throw new NotFoundException("Formato de foto não suportado.");
        }
        String mime = header.substring(0, header.length() - ";base64".length()).trim().toLowerCase();
        if (!ALLOWED_IMAGE_MIME.contains(mime)) {
            throw new NotFoundException("Tipo de imagem não permitido.");
        }

        String tagValue = Integer.toHexString(Math.abs(trimmed.hashCode()));
        EntityTag etag = new EntityTag(tagValue);
        CacheControl cc = new CacheControl();
        cc.setMaxAge(300);
        cc.setPrivate(isPrivate);

        if (ifNoneMatch != null && ifNoneMatch.replace("\"", "").trim().equals(tagValue)) {
            return Response.notModified(etag).cacheControl(cc).build();
        }

        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(base64Body);
        } catch (IllegalArgumentException ex) {
            throw new NotFoundException("Foto corrompida.");
        }
        if (!PhotoUrlValidator.matchesMagicBytes(mime, bytes)) {
            throw new NotFoundException("Foto inválida.");
        }

        return Response.ok(bytes, mime)
                .tag(etag)
                .cacheControl(cc)
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .build();
    }
}
