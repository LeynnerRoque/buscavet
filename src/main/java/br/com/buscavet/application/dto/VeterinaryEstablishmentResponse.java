package br.com.buscavet.application.dto;

import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;
import br.com.buscavet.domain.service.OpeningHoursEvaluator;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

public record VeterinaryEstablishmentResponse(
        Long id,
        String internalId,
        Long osmId,
        String osmType,
        String externalId,
        String cnpj,
        String name,
        String type,
        String typeLabel,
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
        Boolean openNow,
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
        String verificationStatus,
        Double distanceKm,
        String googleMapsUrl,
        String openStreetMapUrl) {

    public static VeterinaryEstablishmentResponse from(VeterinaryEstablishment est, Double distanceKm) {
        Double roundedDistance = distanceKm == null ? null : Math.round(distanceKm * 100.0) / 100.0;
        Boolean openNow = OpeningHoursEvaluator.isOpenNow(est.openingHours(), est.open24Hours());
        String googleUrl = String.format(Locale.ROOT,
                "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f",
                est.latitude(), est.longitude());
        String osmUrl = (est.osmType() != null && est.osmId() != null)
                ? String.format(Locale.ROOT, "https://www.openstreetmap.org/%s/%d", est.osmType(), est.osmId())
                : String.format(Locale.ROOT,
                "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=17/%.6f/%.6f",
                est.latitude(), est.longitude(), est.latitude(), est.longitude());

        return new VeterinaryEstablishmentResponse(
                est.id(),
                est.internalId(),
                est.osmId(),
                est.osmType(),
                est.externalId(),
                est.cnpj(),
                est.name(),
                est.type().name(),
                est.type().displayName(),
                est.address(),
                est.neighborhood(),
                est.city(),
                est.state(),
                est.region(),
                est.postalCode(),
                est.latitude(),
                est.longitude(),
                est.geoPrecision(),
                est.phone(),
                est.email(),
                est.whatsapp(),
                est.website(),
                est.openingHours(),
                est.open24Hours(),
                openNow,
                est.emergencyCare(),
                est.wildAnimalsCare(),
                est.exoticAnimalsCare(),
                est.surgeryService(),
                est.hospitalizationService(),
                est.specialties(),
                est.services(),
                est.crmv(),
                est.dataSource(),
                est.importedAt(),
                est.lastUpdated(),
                est.verificationStatus(),
                roundedDistance,
                googleUrl,
                osmUrl);
    }
}
