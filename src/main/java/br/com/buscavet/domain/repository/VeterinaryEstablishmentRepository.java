package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface VeterinaryEstablishmentRepository {
    Optional<VeterinaryEstablishment> findById(long id);

    Optional<VeterinaryEstablishment> findByExternalId(String externalId);

    default Optional<VeterinaryEstablishment> findByInternalId(String internalId) {
        return Optional.empty();
    }

    List<VeterinaryEstablishment> findWithinBounds(GeoBounds bounds, int limit);

    VeterinaryEstablishment save(VeterinaryEstablishment establishment);

    VeterinaryEstablishment update(VeterinaryEstablishment establishment);

    long countAll();

    default int reload() {
        return (int) Math.min(Integer.MAX_VALUE, countAll());
    }

    default Map<String, Long> countByState() {
        return Map.of();
    }

    default String storageMode() {
        return "unknown";
    }
}
