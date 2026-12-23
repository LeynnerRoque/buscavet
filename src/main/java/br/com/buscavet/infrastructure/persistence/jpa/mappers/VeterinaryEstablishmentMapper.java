package br.com.buscavet.infrastructure.persistence.jpa.mappers;

import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.infrastructure.persistence.jpa.entities.VeterinaryEstablishmentJpaEntity;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Arrays;
import java.util.List;

@ApplicationScoped
public class VeterinaryEstablishmentMapper {
    private static final String DELIMITER = "|";

    public VeterinaryEstablishment toDomain(VeterinaryEstablishmentJpaEntity entity) {
        return new VeterinaryEstablishment(
                entity.id,
                entity.internalId,
                entity.osmId,
                entity.osmType,
                entity.externalId,
                entity.cnpj,
                entity.name,
                entity.type,
                entity.address,
                entity.neighborhood,
                entity.city,
                entity.state,
                entity.region,
                entity.postalCode,
                entity.latitude,
                entity.longitude,
                entity.geoPrecision,
                entity.phone,
                entity.email,
                entity.whatsapp,
                entity.website,
                entity.openingHours,
                entity.open24Hours,
                entity.emergencyCare,
                entity.wildAnimalsCare,
                entity.exoticAnimalsCare,
                entity.surgeryService,
                entity.hospitalizationService,
                splitValues(entity.specialties),
                splitValues(entity.services),
                entity.crmv,
                entity.dataSource,
                entity.importedAt,
                entity.lastUpdated,
                entity.verificationStatus);
    }

    public VeterinaryEstablishmentJpaEntity toEntity(VeterinaryEstablishment domain) {
        VeterinaryEstablishmentJpaEntity entity = new VeterinaryEstablishmentJpaEntity();
        entity.id = domain.id();
        copyFields(domain, entity);
        return entity;
    }

    public void copyFields(VeterinaryEstablishment domain, VeterinaryEstablishmentJpaEntity entity) {
        entity.internalId = domain.internalId();
        entity.osmId = domain.osmId();
        entity.osmType = domain.osmType();
        entity.externalId = domain.externalId();
        entity.cnpj = domain.cnpj();
        entity.name = domain.name();
        entity.type = domain.type();
        entity.address = domain.address();
        entity.neighborhood = domain.neighborhood();
        entity.city = domain.city();
        entity.state = domain.state();
        entity.region = domain.region();
        entity.postalCode = domain.postalCode();
        entity.latitude = domain.latitude();
        entity.longitude = domain.longitude();
        entity.geoPrecision = domain.geoPrecision();
        entity.phone = domain.phone();
        entity.email = domain.email();
        entity.whatsapp = domain.whatsapp();
        entity.website = domain.website();
        entity.openingHours = domain.openingHours();
        entity.open24Hours = domain.open24Hours();
        entity.emergencyCare = domain.emergencyCare();
        entity.wildAnimalsCare = domain.wildAnimalsCare();
        entity.exoticAnimalsCare = domain.exoticAnimalsCare();
        entity.surgeryService = domain.surgeryService();
        entity.hospitalizationService = domain.hospitalizationService();
        entity.specialties = joinValues(domain.specialties(), 500);
        entity.services = joinValues(domain.services(), 500);
        entity.crmv = domain.crmv();
        entity.dataSource = domain.dataSource();
        entity.importedAt = domain.importedAt();
        entity.lastUpdated = domain.lastUpdated();
        entity.verificationStatus = domain.verificationStatus();
    }

    private List<String> splitValues(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split("[|;]"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private String joinValues(List<String> values, int maxLength) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        String joined = String.join(DELIMITER, values);
        return joined.length() <= maxLength ? joined : joined.substring(0, maxLength);
    }
}
