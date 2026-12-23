package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.EstablishmentType;

import java.time.Instant;
import java.util.List;

public record VeterinaryEstablishment(
        Long id,
        String internalId,
        Long osmId,
        String osmType,
        String externalId,
        String cnpj,
        String name,
        EstablishmentType type,
        String address,
        String neighborhood,
        String city,
        String state,
        String region,
        String postalCode,
        double latitude,
        double longitude,
        String geoPrecision,
        String phone,
        String email,
        String whatsapp,
        String website,
        String openingHours,
        boolean open24Hours,
        boolean emergencyCare,
        boolean wildAnimalsCare,
        boolean exoticAnimalsCare,
        boolean surgeryService,
        boolean hospitalizationService,
        List<String> specialties,
        List<String> services,
        String crmv,
        String dataSource,
        Instant importedAt,
        Instant lastUpdated,
        String verificationStatus) {

    public VeterinaryEstablishment {
        new GeoLocation(latitude, longitude);
        if (type == null) {
            throw new IllegalArgumentException("Establishment type is required");
        }
        if (dataSource == null || dataSource.isBlank()) {
            throw new IllegalArgumentException("dataSource is required");
        }
        specialties = specialties == null ? List.of() : List.copyOf(specialties);
        services = services == null ? List.of() : List.copyOf(services);
        if (lastUpdated == null) {
            lastUpdated = Instant.now();
        }
        if (importedAt == null) {
            importedAt = lastUpdated;
        }
    }

    /**
     * Construtor de compatibilidade para fontes sem campos administrativos expandidos.
     */
    public VeterinaryEstablishment(
            Long id,
            String externalId,
            String name,
            EstablishmentType type,
            String address,
            String city,
            String state,
            double latitude,
            double longitude,
            String phone,
            String whatsapp,
            String website,
            String openingHours,
            boolean open24Hours,
            boolean emergencyCare,
            boolean wildAnimalsCare,
            boolean exoticAnimalsCare,
            boolean surgeryService,
            boolean hospitalizationService,
            List<String> specialties,
            List<String> services,
            String crmv,
            String dataSource,
            Instant lastUpdated) {
        this(
                id, null, null, null, externalId, null,
                name, type, address, null, city, state, null, null,
                latitude, longitude, null,
                phone, null, whatsapp, website, openingHours,
                open24Hours, emergencyCare, wildAnimalsCare, exoticAnimalsCare,
                surgeryService, hospitalizationService,
                specialties, services, crmv,
                dataSource, lastUpdated, lastUpdated, null);
    }
}
