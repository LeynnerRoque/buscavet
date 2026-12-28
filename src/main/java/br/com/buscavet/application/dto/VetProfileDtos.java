package br.com.buscavet.application.dto;

import br.com.buscavet.domain.model.templates.DaySchedule;
import br.com.buscavet.domain.model.templates.ServiceRequestItem;
import br.com.buscavet.domain.model.templates.VetProfile;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class VetProfileDtos {
    private VetProfileDtos() {}

    public record VetProfileUpsertRequest(
            String nome,
            String crmv,
            String email,
            String telefone,
            String cidade,
            String photoUrl,
            List<String> especialidades,
            boolean acceptsInsurance,
            List<String> insurances,
            boolean homeService,
            BigDecimal clinicPrice,
            BigDecimal homeVisitPrice,
            boolean open24Hours,
            List<DaySchedule> weeklySchedule,
            double latitude,
            double longitude
    ) {}

    public record VetProfileResponse(
            Long id,
            String nome,
            String crmv,
            String email,
            String telefone,
            String cidade,
            String photoUrl,
            List<String> especialidades,
            boolean acceptsInsurance,
            List<String> insurances,
            boolean homeService,
            BigDecimal clinicPrice,
            BigDecimal homeVisitPrice,
            boolean open24Hours,
            List<DaySchedule> weeklySchedule,
            double latitude,
            double longitude,
            Double distanceKm,
            Instant updatedAt,
            Double averageRating,
            Long reviewCount
    ) {
        public static VetProfileResponse fromDomain(VetProfile profile, Double distanceKm) {
            return fromDomain(profile, distanceKm, 0.0, 0L);
        }

        public static VetProfileResponse fromDomain(VetProfile profile, Double distanceKm, Double averageRating, Long reviewCount) {
            return new VetProfileResponse(
                    profile.id(),
                    profile.nome(),
                    profile.crmv(),
                    profile.email(),
                    profile.telefone(),
                    profile.cidade(),
                    profile.photoUrl(),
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
                    distanceKm,
                    profile.updatedAt(),
                    averageRating == null ? 0.0 : averageRating,
                    reviewCount == null ? 0L : reviewCount
            );
        }
    }

    public record CreateServiceRequestPayload(
            String tutorName,
            String petName,
            String petSpecies,
            String serviceType,
            String insuranceName,
            String notes
    ) {}

    public record ServiceRequestResponse(
            Long id,
            Long vetProfileId,
            String tutorName,
            String petName,
            String petSpecies,
            String serviceType,
            String insuranceName,
            String notes,
            String status,
            Instant requestedAt
    ) {
        public static ServiceRequestResponse fromDomain(ServiceRequestItem item) {
            return new ServiceRequestResponse(
                    item.id(),
                    item.vetProfileId(),
                    item.tutorName(),
                    item.petName(),
                    item.petSpecies(),
                    item.serviceType(),
                    item.insuranceName(),
                    item.notes(),
                    item.status() == null ? "PENDING" : item.status().name(),
                    item.requestedAt()
            );
        }
    }
}