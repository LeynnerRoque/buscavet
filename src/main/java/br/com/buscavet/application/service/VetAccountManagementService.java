package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.VetProfileDtos.CreateServiceRequestPayload;
import br.com.buscavet.application.dto.VetProfileDtos.ServiceRequestResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileUpsertRequest;
import br.com.buscavet.domain.model.ServiceRequestItem;
import br.com.buscavet.domain.model.VetProfile;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@ApplicationScoped
public class VetAccountManagementService {
    private final VetProfileRepository profileRepository;
    private final ServiceRequestRepository requestRepository;

    @Inject
    public VetAccountManagementService(
            VetProfileRepository profileRepository,
            ServiceRequestRepository requestRepository) {
        this.profileRepository = profileRepository;
        this.requestRepository = requestRepository;
    }

    public List<VetProfileResponse> findPublicProfiles(Double lat, Double lng, Double radiusKm) {
        return profileRepository.findAll().stream()
                .map(profile -> {
                    Double dist = null;
                    if (lat != null && lng != null) {
                        dist = haversineKm(lat, lng, profile.latitude(), profile.longitude());
                    }
                    return VetProfileResponse.fromDomain(profile, dist);
                })
                .filter(item -> radiusKm == null || item.distanceKm() == null || item.distanceKm() <= radiusKm)
                .toList();
    }

    public Optional<VetProfileResponse> findPublicProfileById(long id, Double lat, Double lng) {
        return profileRepository.findProfileById(id).map(profile -> {
            Double dist = (lat != null && lng != null)
                    ? haversineKm(lat, lng, profile.latitude(), profile.longitude())
                    : null;
            return VetProfileResponse.fromDomain(profile, dist);
        });
    }

    public Optional<VetProfileResponse> findMyProfile(Long accountId) {
        return profileRepository.findByAccountId(accountId)
                .map(profile -> VetProfileResponse.fromDomain(profile, null));
    }

    @Transactional
    public VetProfileResponse upsertMyProfile(Long accountId, VetProfileUpsertRequest request) {
        validateRequest(request);
        Optional<VetProfile> existingOpt = profileRepository.findByAccountId(accountId);
        List<String> cleanedInsurances = request.acceptsInsurance() && request.insurances() != null
                ? request.insurances().stream().map(String::trim).filter(s -> !s.isBlank()).distinct().toList()
                : List.of();
        List<String> cleanedSpecialties = request.especialidades() == null
                ? List.of()
                : request.especialidades().stream().map(String::trim).filter(s -> !s.isBlank()).distinct().toList();

        VetProfile toSave = new VetProfile(
                existingOpt.map(VetProfile::id).orElse(null),
                accountId,
                request.nome().trim(),
                request.crmv().trim(),
                request.email().trim(),
                request.telefone() == null ? "" : request.telefone().trim(),
                request.cidade().trim(),
                cleanedSpecialties,
                request.acceptsInsurance(),
                cleanedInsurances,
                request.homeService(),
                request.open24Hours(),
                request.open24Hours() ? List.of() : request.weeklySchedule(),
                request.latitude(),
                request.longitude(),
                Instant.now()
        );

        VetProfile saved = profileRepository.save(toSave);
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
        String normalized = status == null ? "" : status.trim().toUpperCase();
        if (!List.of("PENDENTE", "ACEITO", "CONCLUIDO", "RECUSADO").contains(normalized)) {
            throw new BadRequestException("Status inválido");
        }
        ServiceRequestItem existing = requestRepository.findByIdAndVetProfileId(requestId, profile.id())
                .orElseThrow(() -> new NotFoundException("Solicitação não encontrada"));
        ServiceRequestItem updated = new ServiceRequestItem(
                existing.id(),
                existing.vetProfileId(),
                existing.tutorName(),
                existing.petName(),
                existing.petSpecies(),
                existing.serviceType(),
                existing.insuranceName(),
                existing.notes(),
                normalized,
                existing.requestedAt()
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