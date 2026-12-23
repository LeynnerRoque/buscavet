package br.com.buscavet.domain.model.enums;

public enum ServiceModality {
    HOME_VISIT,
    CLINIC;

    public static ServiceModality fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return CLINIC;
        }
        String normalized = raw.trim().toUpperCase();
        return switch (normalized) {
            case "HOME_VISIT", "HOME", "DOMICILIAR", "DOMICILIO" -> HOME_VISIT;
            case "CLINIC", "CLINICA" -> CLINIC;
            default -> throw new IllegalArgumentException("Modalidade de atendimento inválida: " + raw);
        };
    }
}
