package br.com.buscavet.domain.model.templates;

import java.time.Instant;
import java.util.List;

public record VetProfile(
        Long id,
        Long accountId,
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
        boolean open24Hours,
        List<DaySchedule> weeklySchedule,
        double latitude,
        double longitude,
        Instant updatedAt
) {
    public VetProfile {
        especialidades = especialidades == null ? List.of() : List.copyOf(especialidades);
        insurances = acceptsInsurance && insurances != null ? List.copyOf(insurances) : List.of();
        weeklySchedule = open24Hours || weeklySchedule == null ? List.of() : List.copyOf(weeklySchedule);
    }
}