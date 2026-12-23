package br.com.buscavet.domain.model.enums;

public enum ServiceUrgency {
    IMMEDIATE,
    SCHEDULED;

    public static ServiceUrgency fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return IMMEDIATE;
        }
        String normalized = raw.trim().toUpperCase();
        return switch (normalized) {
            case "IMMEDIATE", "IMEDIATO" -> IMMEDIATE;
            case "SCHEDULED", "AGENDADO" -> SCHEDULED;
            default -> throw new IllegalArgumentException("Tipo de urgência inválido: " + raw);
        };
    }
}
