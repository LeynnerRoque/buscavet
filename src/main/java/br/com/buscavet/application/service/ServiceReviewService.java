package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.CareLifecycleDtos.CreateReviewRequest;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReputationResponse;
import br.com.buscavet.application.dto.CareLifecycleDtos.ReviewResponse;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.ReputationSummary;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.templates.ServiceReview;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.ServiceReviewRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.ClientErrorException;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.core.Response;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@ApplicationScoped
public class ServiceReviewService {
    private static final Set<String> TUTOR_CRITERIA = Set.of("careQuality", "punctuality", "communication", "professionalism");
    private static final Set<String> VET_CRITERIA = Set.of("communication", "punctuality", "organization");
    private static final Duration EDIT_WINDOW = Duration.ofHours(24);
    private static final Pattern PII_CPF_OR_EMAIL = Pattern.compile("(\\b\\d{3}\\.?\\d{3}\\.?\\d{3}-?\\d{2}\\b|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");
    private static final Pattern OFFENSIVE_TERMS = Pattern.compile("(?i)\\b(idiota|lixo|golpista|vagabundo|burro|desgracado|fdp)\\b");

    private final ServiceReviewRepository reviewRepository;
    private final ServiceRequestRepository requestRepository;
    private final VetProfileRepository vetProfileRepository;
    private final VetAccountRepository accountRepository;

    @Inject
    public ServiceReviewService(
            ServiceReviewRepository reviewRepository,
            ServiceRequestRepository requestRepository,
            VetProfileRepository vetProfileRepository,
            VetAccountRepository accountRepository) {
        this.reviewRepository = reviewRepository;
        this.requestRepository = requestRepository;
        this.vetProfileRepository = vetProfileRepository;
        this.accountRepository = accountRepository;
    }

    @Transactional
    public ReviewResponse submitReview(Long reviewerAccountId, long requestId, CreateReviewRequest payload) {
        if (payload == null || payload.overallRating() == null || payload.overallRating() < 1 || payload.overallRating() > 5) {
            throw new BadRequestException("A nota geral deve estar entre 1 e 5 estrelas.");
        }

        ServiceRequestItem req = requestRepository.findRequestById(requestId)
                .orElseThrow(() -> new NotFoundException("Atendimento não encontrado."));

        if (req.status() != ServiceRequestStatus.COMPLETED) {
            throw new BadRequestException("Somente atendimentos concluídos podem ser avaliados.");
        }

        Long vetAccountId = resolveVetAccountId(req);
        boolean isTutor = req.tutorAccountId() != null && req.tutorAccountId().equals(reviewerAccountId);
        boolean isVet = vetAccountId != null && vetAccountId.equals(reviewerAccountId);

        if (!isTutor && !isVet) {
            throw new ForbiddenException("Apenas participantes deste atendimento podem enviar uma avaliação.");
        }
        if (isTutor && isVet) {
            throw new BadRequestException("Não é permitido avaliar a si mesmo.");
        }

        String reviewerRole = isTutor ? AccountRole.TUTOR.name() : AccountRole.VETERINARIAN.name();
        String targetRole = isTutor ? AccountRole.VETERINARIAN.name() : AccountRole.TUTOR.name();
        Long targetAccountId = isTutor ? vetAccountId : req.tutorAccountId();

        if (targetAccountId == null || targetAccountId.equals(reviewerAccountId)) {
            throw new BadRequestException("Não foi possível identificar o destinatário válido para a avaliação.");
        }

        Map<String, Integer> cleanedCriteria = sanitizeCriteria(payload.criteriaRatings(), isTutor ? TUTOR_CRITERIA : VET_CRITERIA);
        String cleanedComment = sanitizeComment(payload.comment());
        String moderationStatus = evaluateModeration(cleanedComment);

        VetAccount reviewer = accountRepository.findById(reviewerAccountId).orElse(null);
        String reviewerName = reviewer != null ? reviewer.fullName() : (isTutor ? req.tutorName() : "Veterinário");
        Instant now = Instant.now();

        Optional<ServiceReview> existingOpt = reviewRepository.findByRequestIdAndReviewerAccountId(requestId, reviewerAccountId);
        if (existingOpt.isPresent()) {
            throw new ClientErrorException("Você já enviou uma avaliação para este atendimento.", Response.Status.CONFLICT);
        }

        ServiceReview created = reviewRepository.save(new ServiceReview(
                null,
                requestId,
                reviewerAccountId,
                reviewerRole,
                reviewerName,
                targetAccountId,
                targetRole,
                payload.overallRating(),
                cleanedCriteria,
                cleanedComment,
                moderationStatus,
                now,
                now
        ));
        return ReviewResponse.fromDomain(created, req.petName());
    }

    public ReputationSummary computeReputation(Long targetAccountId, AccountRole targetRole) {
        if (targetAccountId == null || targetRole == null) {
            return ReputationSummary.empty();
        }
        return reviewRepository.summarizeByTarget(targetAccountId, targetRole.name());
    }

    public ReputationResponse getReputationForTarget(Long targetAccountId, AccountRole targetRole) {
        List<ServiceReview> reviews = reviewRepository.findByTargetAccountIdAndTargetRole(targetAccountId, targetRole.name())
                .stream()
                .filter(r -> !"REMOVED".equals(r.moderationStatus()))
                .toList();
        List<ReviewResponse> enriched = reviews.stream()
                .map(r -> {
                    String petName = requestRepository.findRequestById(r.requestId())
                            .map(ServiceRequestItem::petName)
                            .orElse(null);
                    return ReviewResponse.fromDomain(r, petName);
                })
                .toList();
        return ReputationResponse.ofResponses(summarize(reviews), enriched);
    }

    public ReputationResponse getPublicVetProfileReviews(long vetProfileId) {
        VetProfile profile = vetProfileRepository.findProfileById(vetProfileId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado."));
        return getReputationForTarget(profile.accountId(), AccountRole.VETERINARIAN);
    }

    public List<ReviewResponse> listForRequest(long requestId) {
        String petName = requestRepository.findRequestById(requestId)
                .map(ServiceRequestItem::petName)
                .orElse(null);
        return listForRequest(requestId, petName);
    }

    public List<ReviewResponse> listForRequest(long requestId, String petName) {
        return reviewRepository.findReviewsByRequestId(requestId).stream()
                .filter(r -> !"REMOVED".equals(r.moderationStatus()))
                .map(r -> ReviewResponse.fromDomain(r, petName))
                .toList();
    }

    private ReputationSummary summarize(List<ServiceReview> reviews) {
        if (reviews.isEmpty()) {
            return ReputationSummary.empty();
        }
        Map<Integer, Long> dist = new LinkedHashMap<>();
        for (int i = 1; i <= 5; i++) {
            dist.put(i, 0L);
        }
        long sum = 0;
        for (ServiceReview r : reviews) {
            int star = Math.max(1, Math.min(5, r.overallRating()));
            sum += star;
            dist.put(star, dist.get(star) + 1);
        }
        double avg = Math.round(((double) sum / reviews.size()) * 10.0) / 10.0;
        return new ReputationSummary(avg, reviews.size(), dist);
    }

    private Long resolveVetAccountId(ServiceRequestItem req) {
        if (req.vetAccountId() != null) {
            return req.vetAccountId();
        }
        return vetProfileRepository.findProfileById(req.vetProfileId())
                .map(VetProfile::accountId)
                .orElse(null);
    }

    private Map<String, Integer> sanitizeCriteria(Map<String, Integer> raw, Set<String> allowedKeys) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> cleaned = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> entry : raw.entrySet()) {
            if (entry.getKey() != null && allowedKeys.contains(entry.getKey()) && entry.getValue() != null) {
                int v = entry.getValue();
                if (v < 1 || v > 5) {
                    throw new BadRequestException("Critérios de avaliação devem estar entre 1 e 5.");
                }
                cleaned.put(entry.getKey(), v);
            }
        }
        return cleaned;
    }

    private String sanitizeComment(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").trim();
        if (cleaned.length() > 800) {
            throw new BadRequestException("O comentário pode ter no máximo 800 caracteres.");
        }
        return cleaned;
    }

    private String evaluateModeration(String comment) {
        if (comment == null || comment.isBlank()) {
            return "PUBLISHED";
        }
        if (OFFENSIVE_TERMS.matcher(comment).find() || PII_CPF_OR_EMAIL.matcher(comment).find()) {
            return "FLAGGED";
        }
        return "PUBLISHED";
    }
}
