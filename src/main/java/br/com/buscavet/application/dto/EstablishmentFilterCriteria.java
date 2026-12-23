package br.com.buscavet.application.dto;

import br.com.buscavet.domain.model.enums.EstablishmentType;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

public record EstablishmentFilterCriteria(
        HoursMode hoursMode,
        Set<EstablishmentType> types,
        boolean wildAnimals,
        boolean exoticAnimals,
        boolean emergency,
        boolean surgery,
        boolean hospitalization) {

    public enum HoursMode {
        ALL,
        OPEN_NOW,
        OPEN_24H;

        public static HoursMode fromString(String value) {
            if (value == null || value.isBlank()) {
                return ALL;
            }
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "all", "todos" -> ALL;
                case "open_now", "opennow", "aberto" -> OPEN_NOW;
                case "24h", "open_24h", "24hours" -> OPEN_24H;
                default -> throw new IllegalArgumentException("Invalid hours filter: " + value);
            };
        }
    }

    public static Set<EstablishmentType> parseTypes(String typesParam) {
        if (typesParam == null || typesParam.isBlank()) {
            return Set.of();
        }
        Set<EstablishmentType> parsed = EnumSet.noneOf(EstablishmentType.class);
        for (String token : typesParam.split(",")) {
            if (!token.isBlank()) {
                parsed.add(EstablishmentType.fromString(token));
            }
        }
        return Set.copyOf(parsed);
    }
}
