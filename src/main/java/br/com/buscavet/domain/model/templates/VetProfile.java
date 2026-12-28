package br.com.buscavet.domain.model.templates;

import java.math.BigDecimal;
import java.math.RoundingMode;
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
        BigDecimal clinicPrice,
        BigDecimal homeVisitPrice,
        boolean open24Hours,
        List<DaySchedule> weeklySchedule,
        double latitude,
        double longitude,
        Instant updatedAt
) {
    public VetProfile {
        especialidades = especialidades == null ? List.of() : List.copyOf(especialidades);
        insurances = acceptsInsurance && insurances != null ? List.copyOf(insurances) : List.of();
        clinicPrice = clinicPrice == null ? null : clinicPrice.setScale(2, RoundingMode.HALF_UP);
        homeVisitPrice = homeService && homeVisitPrice != null ? homeVisitPrice.setScale(2, RoundingMode.HALF_UP) : null;
        weeklySchedule = open24Hours || weeklySchedule == null ? List.of() : List.copyOf(weeklySchedule);
    }
}