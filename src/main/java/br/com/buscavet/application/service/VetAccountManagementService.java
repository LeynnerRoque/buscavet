package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.VetProfileDtos.CreateServiceRequestPayload;
import br.com.buscavet.application.dto.VetProfileDtos.PublicVetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.ServiceRequestResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileResponse;
import br.com.buscavet.application.dto.VetProfileDtos.VetProfileUpsertRequest;
import br.com.buscavet.domain.model.DaySchedule;
import br.com.buscavet.domain.model.GeoLocation;
import br.com.buscavet.domain.model.ServiceRequestItem;
import br.com.buscavet.domain.model.VetProfile;
import br.com.buscavet.domain.repository.ServiceRequestRepository;
import br.com.buscavet.domain.repository.VetProfileRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotFoundException;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@ApplicationScoped
public class VetAccountManagementService {
    private static final Logger LOG = Logger.getLogger(VetAccountManagementService.class);
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]{1,64}@[^\\s@]{1,180}\\.[^\\s@]{2,63}$");
    private static final Set<String> VALID_STATUSES = Set.of("PENDENTE", "ACEITO", "CONCLUIDO", "RECUSADO");
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_LIST_ITEMS = 20;
    private static final int MAX_SCHEDULE_DAYS = 7;

    private final VetProfileRepository profileRepository;
    private final ServiceRequestRepository requestRepository;

    @Inject
    public VetAccountManagementService(
            VetProfileRepository profileRepository,
            ServiceRequestRepository requestRepository) {
        this.profileRepository = profileRepository;
        this.requestRepository = requestRepository;
    }

    public List<PublicVetProfileResponse> findPublicProfiles(
            Double lat,
            Double lng,
            Double radiusKm,
            Integer page,
            Integer size) {
        if ((lat == null) != (lng == null)) {
            throw new BadRequestException("lat e lng devem ser informados juntos");
        }
        if (lat != null && lng != null) {
            new GeoLocation(lat, lng);
        }
        if (radiusKm != null && (!Double.isFinite(radiusKm) || radiusKm <= 0 || radiusKm > 500)) {
            throw new BadRequestException("radiusKm deve estar entre 0 e 500");
        }
        int safePage = page == null ? 0 : Math.max(0, page);
        int safeSize = size == null ? DEFAULT_PAGE_SIZE : Math.max(1, Math.min(size, MAX_PAGE_SIZE));

        return profileRepository.findAll().stream()
                .map(profile -> {
                    Double dist = (lat != null && lng != null)
                            ? haversineKm(lat, lng, profile.latitude(), profile.longitude())
                            : null;
                    return PublicVetProfileResponse.fromDomain(profile, dist);
                })
                .filter(item -> radiusKm == null || item.distanceKm() == null || item.distanceKm() <= radiusKm)
                .skip((long) safePage * safeSize)
                .limit(safeSize)
                .toList();
    }

    public Optional<PublicVetProfileResponse> findPublicProfileById(long id, Double lat, Double lng) {
        if ((lat == null) != (lng == null)) {
            throw new BadRequestException("lat e lng devem ser informados juntos");
        }
        if (lat != null && lng != null) {
            new GeoLocation(lat, lng);
        }
        return profileRepository.findProfileById(id).map(profile -> {
            Double dist = (lat != null && lng != null)
                    ? haversineKm(lat, lng, profile.latitude(), profile.longitude())
                    : null;
            return PublicVetProfileResponse.fromDomain(profile, dist);
        });
    }

    public Optional<VetProfileResponse> findMyProfile(Long accountId) {
        return profileRepository.findByAccountId(accountId)
                .map(profile -> VetProfileResponse.fromDomain(profile, null));
    }

    @Transactional
    public VetProfileResponse upsertMyProfile(Long accountId, VetProfileUpsertRequest request) {
        validateRequest(request);
        boolean acceptsInsurance = Boolean.TRUE.equals(request.acceptsInsurance());
        boolean homeService = Boolean.TRUE.equals(request.homeService());
        boolean open24Hours = Boolean.TRUE.equals(request.open24Hours());
        Optional<VetProfile> existingOpt = profileRepository.findByAccountId(accountId);
        List<String> cleanedInsurances = acceptsInsurance && request.insurances() != null
                ? request.insurances().stream()
                        .map(VetAccountManagementService::sanitizeText)
                        .filter(s -> !s.isBlank())
                        .peek(s -> requireMaxLen(s, "convênio", 100))
                        .distinct()
                        .limit(MAX_LIST_ITEMS)
                        .toList()
                : List.of();
        List<String> cleanedSpecialties = request.especialidades() == null
                ? List.of()
                : request.especialidades().stream()
                        .map(VetAccountManagementService::sanitizeText)
                        .filter(s -> !s.isBlank())
                        .peek(s -> requireMaxLen(s, "especialidade", 100))
                        .distinct()
                        .limit(MAX_LIST_ITEMS)
                        .toList();
        List<DaySchedule> cleanedSchedule = open24Hours || request.weeklySchedule() == null
                ? List.of()
                : request.weeklySchedule().stream().limit(MAX_SCHEDULE_DAYS).toList();

        VetProfile toSave = new VetProfile(
                existingOpt.map(VetProfile::id).orElse(null),
                accountId,
                sanitizeText(request.nome()),
                sanitizeText(request.crmv()),
                sanitizeText(request.email()).toLowerCase(),
                sanitizeText(request.telefone()),
                sanitizeText(request.cidade()),
                cleanedSpecialties,
                acceptsInsurance,
                cleanedInsurances,
                homeService,
                open24Hours,
                cleanedSchedule,
                request.latitude(),
                request.longitude(),
                Instant.now()
        );

        VetProfile saved = profileRepository.save(toSave);
        LOG.infof("VET_PROFILE_SAVED accountId=%d profileId=%d", accountId, saved.id());
        return VetProfileResponse.fromDomain(saved, null);
    }

    @Transactional
    public boolean deleteMyProfile(Long accountId) {
        Optional<VetProfile> existing = profileRepository.findByAccountId(accountId);
        if (existing.isEmpty()) {
            return false;
        }
        long removedRequests = requestRepository.deleteByVetProfileId(existing.get().id());
        boolean deleted = profileRepository.deleteByAccountId(accountId);
        LOG.infof("VET_PROFILE_DELETED accountId=%d profileId=%d orphanedRequestsRemoved=%d",
                accountId, existing.get().id(), removedRequests);
        return deleted;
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
        String tutorName = sanitizeText(payload.tutorName());
        String petName = sanitizeText(payload.petName());
        String petSpecies = isBlank(payload.petSpecies()) ? "Pet" : sanitizeText(payload.petSpecies());
        String serviceType = isBlank(payload.serviceType()) ? "Consulta" : sanitizeText(payload.serviceType());
        String insuranceName = sanitizeText(payload.insuranceName());
        String notes = sanitizeText(payload.notes());

        requireMaxLen(tutorName, "tutorName", 160);
        requireMaxLen(petName, "petName", 120);
        requireMaxLen(petSpecies, "petSpecies", 80);
        requireMaxLen(serviceType, "serviceType", 100);
        requireMaxLen(insuranceName, "insuranceName", 120);
        requireMaxLen(notes, "notes", 600);

        ServiceRequestItem saved = requestRepository.save(new ServiceRequestItem(
                null,
                vetProfileId,
                tutorName,
                petName,
                petSpecies,
                serviceType,
                insuranceName,
                notes,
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
        if (!VALID_STATUSES.contains(normalized)) {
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
        requireMaxLen(request.nome().trim(), "nome", 160);
        requireMaxLen(request.crmv().trim(), "crmv", 80);
        requireMaxLen(request.email().trim(), "email", 180);
        requireMaxLen(request.cidade().trim(), "cidade", 120);
        if (request.telefone() != null) {
            requireMaxLen(request.telefone().trim(), "telefone", 50);
        }
        if (!EMAIL_PATTERN.matcher(request.email().trim()).matches()) {
            throw new BadRequestException("E-mail de contato inválido");
        }
        if (request.latitude() == null || request.longitude() == null
                || !Double.isFinite(request.latitude()) || !Double.isFinite(request.longitude())
                || request.latitude() < -90.0 || request.latitude() > 90.0
                || request.longitude() < -180.0 || request.longitude() > 180.0) {
            throw new BadRequestException("Latitude (-90..90) e longitude (-180..180) válidas são obrigatórias");
        }
        if (request.especialidades() != null && request.especialidades().size() > MAX_LIST_ITEMS) {
            throw new BadRequestException("Número máximo de especialidades excedido (" + MAX_LIST_ITEMS + ")");
        }
        if (request.insurances() != null && request.insurances().size() > MAX_LIST_ITEMS) {
            throw new BadRequestException("Número máximo de convênios excedido (" + MAX_LIST_ITEMS + ")");
        }
        if (request.weeklySchedule() != null && request.weeklySchedule().size() > MAX_SCHEDULE_DAYS) {
            throw new BadRequestException("Grade semanal inválida");
        }
    }

    private static void requireMaxLen(String value, String fieldName, int maxLength) {
        if (value != null && value.length() > maxLength) {
            throw new BadRequestException(fieldName + " deve ter no máximo " + maxLength + " caracteres");
        }
    }

    private static String sanitizeText(String raw) {
        if (raw == null) {
            return "";
        }
        // Remove caracteres de controle ASCII (exceto quebra de linha/tab em observações)
        return raw.replaceAll("[\\p{Cntrl}&&[^\n\r\t]]", "").trim();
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
