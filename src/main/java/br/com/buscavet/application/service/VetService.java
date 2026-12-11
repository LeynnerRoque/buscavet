package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.SpecialtyResponse;
import br.com.buscavet.application.dto.VetCreateRequest;
import br.com.buscavet.application.dto.VetResponse;
import br.com.buscavet.application.exception.VetAlreadyExistsException;
import br.com.buscavet.domain.model.GeoLocation;
import br.com.buscavet.domain.model.Specialty;
import br.com.buscavet.domain.model.Vet;
import br.com.buscavet.domain.repository.SpecialtyRepository;
import br.com.buscavet.domain.repository.VetRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.regex.Pattern;

@ApplicationScoped
public class VetService {
    private static final double EARTH_RADIUS_KM = 6371.0088;
    private static final Pattern EMAIL_PATTERN = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final Pattern PHONE_PATTERN = Pattern.compile("^[0-9+()\\-.\\s]{8,50}$");

    private final VetRepository vetRepository;
    private final SpecialtyRepository specialtyRepository;

    @Inject
    public VetService(VetRepository vetRepository, SpecialtyRepository specialtyRepository) {
        this.vetRepository = vetRepository;
        this.specialtyRepository = specialtyRepository;
    }

    private static final int DEFAULT_PAGE_SIZE = 50;
    private static final int MAX_PAGE_SIZE = 100;

    public List<VetResponse> findNearby(Double latitude, Double longitude, Double radiusKm) {
        return findNearby(latitude, longitude, radiusKm, 0, DEFAULT_PAGE_SIZE);
    }

    public List<VetResponse> findNearby(Double latitude, Double longitude, Double radiusKm, Integer page, Integer size) {
        int safePage = page == null ? 0 : Math.max(0, page);
        int safeSize = size == null ? DEFAULT_PAGE_SIZE : Math.max(1, Math.min(size, MAX_PAGE_SIZE));
        List<Vet> vets = vetRepository.listAllVets();
        if (latitude == null || longitude == null) {
            return vets.stream()
                    .skip((long) safePage * safeSize)
                    .limit(safeSize)
                    .map(this::toResponse)
                    .toList();
        }
        GeoLocation origin = new GeoLocation(latitude, longitude);
        double radius = radiusKm == null ? 20 : radiusKm;
        return vets.stream()
                .filter(vet -> distanceKm(origin, new GeoLocation(vet.latitude(), vet.longitude())) <= radius)
                .sorted(Comparator.comparingDouble(vet ->
                        distanceKm(origin, new GeoLocation(vet.latitude(), vet.longitude()))))
                .skip((long) safePage * safeSize)
                .limit(safeSize)
                .map(this::toResponse)
                .toList();
    }

    public Optional<VetResponse> findById(long id) {
        return vetRepository.findById(id).map(this::toResponse);
    }

    public List<SpecialtyResponse> listSpecialties() {
        return specialtyRepository.listAllSpecialties().stream()
                .map(specialty -> new SpecialtyResponse(specialty.id(), specialty.nome()))
                .toList();
    }

    @Transactional
    public VetResponse create(VetCreateRequest request, Long ownerAccountId) {
        validate(request);
        String crmv = request.crmv().trim();
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (vetRepository.existsByCrmvOrEmail(crmv, email)) {
            throw new VetAlreadyExistsException();
        }

        List<Specialty> specialties = resolveSpecialties(request.especialidades());
        Vet vet = new Vet(
                null,
                crmv,
                request.nome().trim(),
                email,
                request.cidade().trim(),
                request.latitude(),
                request.longitude(),
                normalizePhone(request.telefone()),
                specialties,
                ownerAccountId);
        return toResponse(vetRepository.save(vet));
    }

    @Transactional
    public Optional<VetResponse> update(long id, VetCreateRequest request, Long requesterAccountId, boolean isAdmin) {
        Optional<Vet> existingOpt = vetRepository.findById(id);
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }
        Vet existing = existingOpt.get();
        if (!canModify(existing, requesterAccountId, isAdmin)) {
            throw new jakarta.ws.rs.ForbiddenException("Sem permissão para alterar este cadastro");
        }
        validate(request);
        String crmv = request.crmv().trim();
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (vetRepository.existsByCrmvOrEmailExcludingId(crmv, email, id)) {
            throw new VetAlreadyExistsException();
        }
        List<Specialty> specialties = resolveSpecialties(request.especialidades());
        Vet vet = new Vet(
                id,
                crmv,
                request.nome().trim(),
                email,
                request.cidade().trim(),
                request.latitude(),
                request.longitude(),
                normalizePhone(request.telefone()),
                specialties,
                existing.ownerAccountId());
        return Optional.of(toResponse(vetRepository.update(vet)));
    }

    @Transactional
    public boolean delete(long id, Long requesterAccountId, boolean isAdmin) {
        Optional<Vet> existingOpt = vetRepository.findById(id);
        if (existingOpt.isEmpty()) {
            return false;
        }
        if (!canModify(existingOpt.get(), requesterAccountId, isAdmin)) {
            throw new jakarta.ws.rs.ForbiddenException("Sem permissão para remover este cadastro");
        }
        return vetRepository.deleteById(id);
    }

    private static boolean canModify(Vet vet, Long requesterAccountId, boolean isAdmin) {
        if (isAdmin) {
            return true;
        }
        return requesterAccountId != null
                && vet.ownerAccountId() != null
                && vet.ownerAccountId().equals(requesterAccountId);
    }

    private List<Specialty> resolveSpecialties(List<Long> specialtyIds) {
        List<Long> distinctIds = specialtyIds.stream().distinct().toList();
        List<Specialty> specialties = specialtyRepository.findSpecialtiesByIds(distinctIds);
        if (specialties.size() != distinctIds.size()) {
            throw new IllegalArgumentException("One or more specialties do not exist");
        }
        return specialties;
    }

    private String normalizePhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String normalized = phone.trim();
        if (!PHONE_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("telefone must contain between 8 and 50 digits or phone symbols");
        }
        return normalized;
    }

    private void validate(VetCreateRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Request body is required");
        }
        requireText(request.nome(), "nome", 160);
        requireText(request.crmv(), "crmv", 80);
        requireText(request.email(), "email", 160);
        requireText(request.cidade(), "cidade", 120);
        if (!EMAIL_PATTERN.matcher(request.email().trim()).matches()) {
            throw new IllegalArgumentException("email must be valid");
        }
        new GeoLocation(request.latitude(), request.longitude());
        if (request.telefone() != null && !request.telefone().isBlank()) {
            normalizePhone(request.telefone());
        }
        if (request.especialidades() == null || request.especialidades().isEmpty()) {
            throw new IllegalArgumentException("At least one specialty is required");
        }
        if (request.especialidades().stream().anyMatch(id -> id == null || id <= 0)) {
            throw new IllegalArgumentException("Specialty ids must be positive");
        }
    }

    private void requireText(String value, String field, int maximumLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        if (value.trim().length() > maximumLength) {
            throw new IllegalArgumentException(field + " must contain at most " + maximumLength + " characters");
        }
    }

    private VetResponse toResponse(Vet vet) {
        return new VetResponse(
                vet.id(),
                vet.crmv(),
                vet.nome(),
                vet.email(),
                vet.cidade(),
                vet.latitude(),
                vet.longitude(),
                vet.telefone(),
                vet.especialidades().stream()
                        .map(specialty -> new SpecialtyResponse(specialty.id(), specialty.nome()))
                        .toList());
    }

    private double distanceKm(GeoLocation first, GeoLocation second) {
        double latitudeDifference = Math.toRadians(second.latitude() - first.latitude());
        double longitudeDifference = Math.toRadians(second.longitude() - first.longitude());
        double haversine = Math.pow(Math.sin(latitudeDifference / 2), 2)
                + Math.cos(Math.toRadians(first.latitude()))
                * Math.cos(Math.toRadians(second.latitude()))
                * Math.pow(Math.sin(longitudeDifference / 2), 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(haversine));
    }
}
