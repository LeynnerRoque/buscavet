package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.VetProfileDtos.CreateServiceRequestPayload;
import br.com.buscavet.application.dto.VetProfileDtos.ServiceRequestResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileUpsertRequest;
import br.com.buscavet.domain.model.enums.AccountRole;
import br.com.buscavet.domain.model.templates.ReputationSummary;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.enums.ServiceRequestStatus;
import br.com.buscavet.domain.model.templates.VetAccount;
import br.com.buscavet.domain.model.templates.VetProfile;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.VetAccountRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

@ApplicationScoped
public class VetAccountManagementService {
    private static final int MAX_SPECIALTIES = 20;
    private static final int MAX_SPECIALTY_LENGTH = 80;
    private static final BigDecimal MAX_MODALITY_PRICE = new BigDecimal("999999.99");
    private final VetProfileRepository profileRepository;
    private final ServiceRequestRepository requestRepository;
    private final VetAccountRepository accountRepository;
    private final ServiceReviewService reviewService;

    @Inject
    public VetAccountManagementService(
            VetProfileRepository profileRepository,
            ServiceRequestRepository requestRepository,
            VetAccountRepository accountRepository,
            ServiceReviewService reviewService) {
        this.profileRepository = profileRepository;
        this.requestRepository = requestRepository;
        this.accountRepository = accountRepository;
        this.reviewService = reviewService;
    }

    public List<VetProfileResponse> findPublicProfiles(Double lat, Double lng, Double radiusKm) {
        return profileRepository.findAll().stream()
                .map(profile -> {
                    Double dist = null;
                    if (lat != null && lng != null) {
                        dist = haversineKm(lat, lng, profile.latitude(), profile.longitude());
                    }
                    ReputationSummary rep = reviewService.computeReputation(profile.accountId(), AccountRole.VETERINARIAN);
                    VetProfile lightweight = withLightweightAvatar(profile);
                    return VetProfileResponse.fromDomain(lightweight, dist, rep.averageRating(), rep.reviewCount());
                })
                .filter(item -> radiusKm == null || item.distanceKm() == null || item.distanceKm() <= radiusKm)
                .toList();
    }

    public Optional<VetProfileResponse> findPublicProfileById(long id, Double lat, Double lng) {
        return profileRepository.findProfileById(id).map(profile -> {
            Double dist = (lat != null && lng != null)
                    ? haversineKm(lat, lng, profile.latitude(), profile.longitude())
                    : null;
            ReputationSummary rep = reviewService.computeReputation(profile.accountId(), AccountRole.VETERINARIAN);
            return VetProfileResponse.fromDomain(withLightweightAvatar(profile), dist, rep.averageRating(), rep.reviewCount());
        });
    }

    private static VetProfile withLightweightAvatar(VetProfile profile) {
        String raw = profile.photoUrl();
        if (raw == null || raw.isBlank() || !raw.trim().startsWith("data:image/")) {
            return profile;
        }
        String url = "/api/media/avatar/vet/" + profile.id() + "?v=" + Integer.toHexString(Math.abs(raw.trim().hashCode()));
        return new VetProfile(
                profile.id(),
                profile.accountId(),
                profile.nome(),
                profile.crmv(),
                profile.email(),
                profile.telefone(),
                profile.cidade(),
                url,
                profile.especialidades(),
                profile.acceptsInsurance(),
                profile.insurances(),
                profile.homeService(),
                profile.clinicPrice(),
                profile.homeVisitPrice(),
                profile.open24Hours(),
                profile.weeklySchedule(),
                profile.latitude(),
                profile.longitude(),
                profile.updatedAt()
        );
    }

    public Optional<VetProfileResponse> findMyProfile(Long accountId) {
        return profileRepository.findByAccountId(accountId)
                .map(profile -> {
                    ReputationSummary rep = reviewService.computeReputation(profile.accountId(), AccountRole.VETERINARIAN);
                    return VetProfileResponse.fromDomain(profile, null, rep.averageRating(), rep.reviewCount());
                });
    }

    @Transactional
    public VetProfileResponse upsertMyProfile(Long accountId, VetProfileUpsertRequest request) {
        validateRequest(request);
        Optional<VetProfile> existingOpt = profileRepository.findByAccountId(accountId);
        List<String> cleanedInsurances = request.acceptsInsurance() && request.insurances() != null
                ? request.insurances().stream().map(String::trim).filter(s -> !s.isBlank()).distinct().toList()
                : List.of();
        List<String> cleanedSpecialties = validateAndNormalizeSpecialties(request.especialidades());
        BigDecimal validatedClinicPrice = validateOptionalPrice(request.clinicPrice(), "atendimento em clínica");
        BigDecimal validatedHomePrice = request.homeService()
                ? validateOptionalPrice(request.homeVisitPrice(), "atendimento domiciliar")
                : null;

        String validatedPhoto = PhotoUrlValidator.validate(request.photoUrl());

        VetProfile toSave = new VetProfile(
                existingOpt.map(VetProfile::id).orElse(null),
                accountId,
                request.nome().trim(),
                request.crmv().trim(),
                request.email().trim(),
                request.telefone() == null ? "" : request.telefone().trim(),
                request.cidade().trim(),
                validatedPhoto,
                cleanedSpecialties,
                request.acceptsInsurance(),
                cleanedInsurances,
                request.homeService(),
                validatedClinicPrice,
                validatedHomePrice,
                request.open24Hours(),
                request.open24Hours() ? List.of() : request.weeklySchedule(),
                request.latitude(),
                request.longitude(),
                Instant.now()
        );

        VetProfile saved = profileRepository.save(toSave);
        accountRepository.findById(accountId).ifPresent(acc -> accountRepository.save(new VetAccount(
                acc.id(),
                acc.email(),
                acc.fullName(),
                acc.passwordHash(),
                acc.provider(),
                acc.providerSubject(),
                validatedPhoto,
                acc.roles(),
                acc.privacyNoticeAcceptedAt(),
                acc.marketingConsent(),
                acc.marketingConsentUpdatedAt(),
                acc.createdAt()
        )));
        return VetProfileResponse.fromDomain(saved, null);
    }

    @Transactional
    public boolean deleteMyProfile(Long accountId) {
        return profileRepository.deleteByAccountId(accountId);
    }

    public List<ServiceRequestResponse> listMyServiceRequests(Long accountId) {
        VetProfile profile = profileRepository.findByAccountId(accountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado para esta conta"));
        return requestRepository.findByVetProfileId(profile.id()).stream()
                .map(ServiceRequestResponse::fromDomain)
                .toList();
    }

    @Transactional
    public ServiceRequestResponse createServiceRequest(long vetProfileId, CreateServiceRequestPayload payload) {
        profileRepository.findProfileById(vetProfileId)
                .orElseThrow(() -> new NotFoundException("Veterinário não encontrado"));
        if (payload == null || isBlank(payload.tutorName()) || isBlank(payload.petName())) {
            throw new BadRequestException("Nome do tutor e nome do pet são obrigatórios");
        }
        ServiceRequestItem saved = requestRepository.save(new ServiceRequestItem(
                null,
                vetProfileId,
                payload.tutorName().trim(),
                payload.petName().trim(),
                isBlank(payload.petSpecies()) ? "Pet" : payload.petSpecies().trim(),
                isBlank(payload.serviceType()) ? "Consulta" : payload.serviceType().trim(),
                payload.insuranceName() == null ? "" : payload.insuranceName().trim(),
                payload.notes() == null ? "" : payload.notes().trim(),
                "PENDENTE",
                Instant.now()
        ));
        return ServiceRequestResponse.fromDomain(saved);
    }

    @Transactional
    public ServiceRequestResponse updateServiceRequestStatus(Long accountId, long requestId, String status) {
        VetProfile profile = profileRepository.findByAccountId(accountId)
                .orElseThrow(() -> new NotFoundException("Perfil veterinário não encontrado"));
        ServiceRequestStatus target;
        try {
            target = ServiceRequestStatus.fromStringOrLegacy(status);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("Status inválido");
        }
        ServiceRequestItem existing = requestRepository.findByIdAndVetProfileId(requestId, profile.id())
                .orElseThrow(() -> new NotFoundException("Solicitação não encontrada"));
        ServiceRequestItem updated = new ServiceRequestItem(
                existing.id(),
                existing.vetProfileId(),
                existing.vetAccountId() != null ? existing.vetAccountId() : profile.accountId(),
                existing.tutorAccountId(),
                existing.petId(),
                existing.tutorName(),
                existing.petName(),
                existing.petSpecies(),
                existing.specialty(),
                existing.serviceType(),
                existing.modality(),
                existing.urgency(),
                existing.insuranceName(),
                existing.reason(),
                existing.notes(),
                existing.serviceRegion(),
                existing.serviceAddress(),
                existing.serviceAccessNotes(),
                existing.serviceLatitude(),
                existing.serviceLongitude(),
                existing.searchLatitude(),
                existing.searchLongitude(),
                existing.scheduledAt(),
                existing.durationMinutes(),
                existing.confirmedAt(),
                existing.startedAt(),
                existing.completedAt(),
                existing.cancelledAt(),
                existing.expiresAt(),
                existing.rejectionReason(),
                existing.cancellationReason(),
                existing.originalPrice(),
                existing.finalPrice(),
                existing.estimatedValue(),
                target,
                existing.requestedAt(),
                existing.version()
        );
        return ServiceRequestResponse.fromDomain(requestRepository.save(updated));
    }

    private void validateRequest(VetProfileUpsertRequest request) {
        if (request == null || isBlank(request.nome()) || isBlank(request.crmv()) || isBlank(request.email()) || isBlank(request.cidade())) {
            throw new BadRequestException("Nome, CRMV, e-mail e cidade são obrigatórios");
        }
        if (!Double.isFinite(request.latitude()) || !Double.isFinite(request.longitude())) {
            throw new BadRequestException("Latitude e longitude válidas são obrigatórias");
        }
    }

    private List<String> validateAndNormalizeSpecialties(List<String> rawList) {
        if (rawList == null || rawList.isEmpty()) {
            return List.of();
        }
        if (rawList.size() > MAX_SPECIALTIES) {
            throw new BadRequestException("Você pode cadastrar no máximo " + MAX_SPECIALTIES + " especialidades.");
        }
        List<String> normalized = new ArrayList<>();
        Set<String> seenLower = new HashSet<>();
        for (String item : rawList) {
            if (item == null) {
                throw new BadRequestException("Especialidade não pode ser vazia.");
            }
            String cleaned = item.replaceAll("[\\p{Cntrl}]", "").replaceAll("\\s+", " ").trim();
            if (cleaned.isBlank()) {
                throw new BadRequestException("Especialidade não pode ser vazia.");
            }
            if (cleaned.length() > MAX_SPECIALTY_LENGTH) {
                throw new BadRequestException("Cada especialidade pode ter no máximo " + MAX_SPECIALTY_LENGTH + " caracteres.");
            }
            String key = cleaned.toLowerCase(Locale.ROOT);
            if (!seenLower.add(key)) {
                throw new BadRequestException("Especialidade duplicada: " + cleaned);
            }
            normalized.add(cleaned);
        }
        return normalized;
    }

    private BigDecimal validateOptionalPrice(BigDecimal raw, String modalityLabel) {
        if (raw == null) {
            return null;
        }
        BigDecimal scaled = raw.setScale(2, RoundingMode.HALF_UP);
        if (scaled.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestException("O preço de " + modalityLabel + " deve ser maior que zero.");
        }
        if (scaled.compareTo(MAX_MODALITY_PRICE) > 0) {
            throw new BadRequestException("O preço de " + modalityLabel + " excede o limite permitido.");
        }
        return scaled;
    }

    private static boolean isBlank(String v) {
        return v == null || v.isBlank();
    }

    private static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        final double r = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}