package br.com.buscavet.application.service;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.domain.repository.VeterinaryEstablishmentRepository;
import br.com.buscavet.domain.service.DistanceCalculator;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@ApplicationScoped
public class VeterinaryEstablishmentUpsertService {
    private static final double BATCH_PADDING_DEGREES = 0.004;
    private static final double GRID_CELL_DEGREES = 0.01;
    private static final double DUPLICATE_RADIUS_KM = 0.09;

    private final VeterinaryEstablishmentRepository repository;

    @Inject
    public VeterinaryEstablishmentUpsertService(VeterinaryEstablishmentRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public int upsertBatch(List<VeterinaryEstablishment> incoming) {
        if (incoming == null || incoming.isEmpty()) {
            return 0;
        }
        double minLat = Double.POSITIVE_INFINITY;
        double maxLat = Double.NEGATIVE_INFINITY;
        double minLng = Double.POSITIVE_INFINITY;
        double maxLng = Double.NEGATIVE_INFINITY;
        for (VeterinaryEstablishment item : incoming) {
            minLat = Math.min(minLat, item.latitude());
            maxLat = Math.max(maxLat, item.latitude());
            minLng = Math.min(minLng, item.longitude());
            maxLng = Math.max(maxLng, item.longitude());
        }

        GeoBounds batchBounds = new GeoBounds(
                Math.max(-89.9999, minLat - BATCH_PADDING_DEGREES),
                Math.max(-179.9999, minLng - BATCH_PADDING_DEGREES),
                Math.min(89.9999, maxLat + BATCH_PADDING_DEGREES),
                Math.min(179.9999, maxLng + BATCH_PADDING_DEGREES));

        List<VeterinaryEstablishment> existing = repository.findWithinBounds(batchBounds, 5000);
        Map<String, VeterinaryEstablishment> byExternalId = new HashMap<>(existing.size() * 2);
        Map<Long, List<VeterinaryEstablishment>> spatialGrid = new HashMap<>();

        for (VeterinaryEstablishment est : existing) {
            index(est, byExternalId, spatialGrid);
        }

        int processed = 0;
        for (VeterinaryEstablishment candidate : incoming) {
            VeterinaryEstablishment match = candidate.externalId() != null
                    ? byExternalId.get(candidate.externalId())
                    : null;
            if (match == null) {
                match = findNearbyDuplicate(candidate, spatialGrid);
            }
            VeterinaryEstablishment saved;
            if (match != null) {
                saved = repository.update(merge(match, candidate));
            } else {
                saved = repository.save(candidate);
            }
            index(saved, byExternalId, spatialGrid);
            processed++;
        }
        return processed;
    }

    private VeterinaryEstablishment findNearbyDuplicate(
            VeterinaryEstablishment candidate,
            Map<Long, List<VeterinaryEstablishment>> grid) {
        String candidateName = normalize(candidate.name());
        if (candidateName.isEmpty()) {
            return null;
        }
        int latCell = cellIndex(candidate.latitude());
        int lngCell = cellIndex(candidate.longitude());
        for (int dl = -1; dl <= 1; dl++) {
            for (int dg = -1; dg <= 1; dg++) {
                List<VeterinaryEstablishment> bucket = grid.get(cellKey(latCell + dl, lngCell + dg));
                if (bucket == null) continue;
                for (VeterinaryEstablishment other : bucket) {
                    double distKm = DistanceCalculator.haversineKm(
                            candidate.latitude(), candidate.longitude(), other.latitude(), other.longitude());
                    if (distKm <= DUPLICATE_RADIUS_KM && candidateName.equals(normalize(other.name()))) {
                        return other;
                    }
                }
            }
        }
        return null;
    }

    private VeterinaryEstablishment merge(VeterinaryEstablishment existing, VeterinaryEstablishment incoming) {
        Set<String> specialties = new LinkedHashSet<>(existing.specialties());
        specialties.addAll(incoming.specialties());
        Set<String> services = new LinkedHashSet<>(existing.services());
        services.addAll(incoming.services());

        return new VeterinaryEstablishment(
                existing.id(),
                firstNonBlank(incoming.internalId(), existing.internalId()),
                incoming.osmId() != null ? incoming.osmId() : existing.osmId(),
                firstNonBlank(incoming.osmType(), existing.osmType()),
                existing.externalId() != null ? existing.externalId() : incoming.externalId(),
                firstNonBlank(incoming.cnpj(), existing.cnpj()),
                firstNonBlank(incoming.name(), existing.name()),
                incoming.type() != null ? incoming.type() : existing.type(),
                firstNonBlank(incoming.address(), existing.address()),
                firstNonBlank(incoming.neighborhood(), existing.neighborhood()),
                firstNonBlank(incoming.city(), existing.city()),
                firstNonBlank(incoming.state(), existing.state()),
                firstNonBlank(incoming.region(), existing.region()),
                firstNonBlank(incoming.postalCode(), existing.postalCode()),
                incoming.latitude(),
                incoming.longitude(),
                firstNonBlank(incoming.geoPrecision(), existing.geoPrecision()),
                firstNonBlank(incoming.phone(), existing.phone()),
                firstNonBlank(incoming.email(), existing.email()),
                firstNonBlank(incoming.whatsapp(), existing.whatsapp()),
                firstNonBlank(incoming.website(), existing.website()),
                firstNonBlank(incoming.openingHours(), existing.openingHours()),
                existing.open24Hours() || incoming.open24Hours(),
                existing.emergencyCare() || incoming.emergencyCare(),
                existing.wildAnimalsCare() || incoming.wildAnimalsCare(),
                existing.exoticAnimalsCare() || incoming.exoticAnimalsCare(),
                existing.surgeryService() || incoming.surgeryService(),
                existing.hospitalizationService() || incoming.hospitalizationService(),
                List.copyOf(specialties),
                List.copyOf(services),
                firstNonBlank(incoming.crmv(), existing.crmv()),
                incoming.dataSource(),
                existing.importedAt() != null ? existing.importedAt() : incoming.importedAt(),
                Instant.now(),
                firstNonBlank(incoming.verificationStatus(), existing.verificationStatus()));
    }

    private void index(
            VeterinaryEstablishment est,
            Map<String, VeterinaryEstablishment> byExternalId,
            Map<Long, List<VeterinaryEstablishment>> spatialGrid) {
        if (est.externalId() != null) {
            byExternalId.put(est.externalId(), est);
        }
        long key = cellKey(cellIndex(est.latitude()), cellIndex(est.longitude()));
        List<VeterinaryEstablishment> bucket = spatialGrid.computeIfAbsent(key, ignored -> new ArrayList<>());
        bucket.removeIf(item -> item.id() != null && item.id().equals(est.id()));
        bucket.add(est);
    }

    private String firstNonBlank(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary : fallback;
    }

    private String normalize(String text) {
        if (text == null || text.isBlank()) return "";
        return Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private int cellIndex(double value) {
        return (int) Math.floor(value / GRID_CELL_DEGREES);
    }

    private long cellKey(int latCell, int lngCell) {
        return (((long) latCell) << 32) ^ (lngCell & 0xffffffffL);
    }
}
