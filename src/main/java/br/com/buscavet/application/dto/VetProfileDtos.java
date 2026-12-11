package br.com.buscavet.application.dto;

import br.com.buscavet.domain.model.DaySchedule;
import br.com.buscavet.domain.model.ServiceRequestItem;
import br.com.buscavet.domain.model.VetProfile;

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
            List<String> especialidades,
            Boolean acceptsInsurance,
            List<String> insurances,
            Boolean homeService,
            Boolean open24Hours,
            List<DaySchedule> weeklySchedule,
            Double latitude,
            Double longitude
    ) {}

    /**
     * DTO privado retornado apenas ao proprietário autenticado na Vet Home (/api/vet-portal/me/profile).
     */
    public record VetProfileResponse(
            Long id,
            String nome,
            String crmv,
            String email,
            String telefone,
            String cidade,
            List<String> especialidades,
            boolean acceptsInsurance,
            List<String> insurances,
            boolean homeService,
            boolean open24Hours,
            List<DaySchedule> weeklySchedule,
            double latitude,
            double longitude,
            Double distanceKm,
            Instant updatedAt
    ) {
        public static VetProfileResponse fromDomain(VetProfile profile, Double distanceKm) {
            return new VetProfileResponse(
                    profile.id(),
                    profile.nome(),
                    profile.crmv(),
                    profile.email(),
                    profile.telefone(),
                    profile.cidade(),
                    profile.especialidades(),
                    profile.acceptsInsurance(),
                    profile.insurances(),
                    profile.homeService(),
                    profile.open24Hours(),
                    profile.weeklySchedule(),
                    profile.latitude(),
                    profile.longitude(),
                    distanceKm,
                    profile.updatedAt()
            );
        }
    }

    /**
     * DTO público mínimo (/api/vet-portal/public/profiles) — separa perfil público do privado (BV-SEC-014):
     * não expõe e-mail pessoal de conta e aproxima coordenadas (~1 km) quando o atendimento é a domicílio.
     */
    public record PublicVetProfileResponse(
            Long id,
            String nome,
            String crmv,
            String telefone,
            String cidade,
            List<String> especialidades,
            boolean acceptsInsurance,
            List<String> insurances,
            boolean homeService,
            boolean open24Hours,
            List<DaySchedule> weeklySchedule,
            double latitude,
            double longitude,
            boolean approximateLocation,
            Double distanceKm,
            Instant updatedAt
    ) {
        public static PublicVetProfileResponse fromDomain(VetProfile profile, Double distanceKm) {
            boolean approximate = profile.homeService();
            double lat = approximate ? Math.round(profile.latitude() * 100.0) / 100.0 : profile.latitude();
            double lng = approximate ? Math.round(profile.longitude() * 100.0) / 100.0 : profile.longitude();
            Double roundedDist = distanceKm == null ? null : Math.round(distanceKm * 100.0) / 100.0;
            return new PublicVetProfileResponse(
                    profile.id(),
                    profile.nome(),
                    profile.crmv(),
                    profile.telefone(),
                    profile.cidade(),
                    profile.especialidades(),
                    profile.acceptsInsurance(),
                    profile.insurances(),
                    profile.homeService(),
                    profile.open24Hours(),
                    profile.weeklySchedule(),
                    lat,
                    lng,
                    approximate,
                    roundedDist,
                    profile.updatedAt()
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

    public record UpdateServiceRequestStatusPayload(
            String status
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
                    item.status(),
                    item.requestedAt()
            );
        }
    }
}
