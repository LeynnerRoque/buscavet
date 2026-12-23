package br.com.buscavet.domain.model.enums;

import java.util.Locale;

public enum EstablishmentType {
    CLINIC("Clínica Veterinária"),
    HOSPITAL("Hospital Veterinário"),
    OFFICE("Consultório Veterinário"),
    PET_SHOP_VET("Pet Shop com Veterinário"),
    EMERGENCY_CENTER("Pronto-Socorro Veterinário"),
    OTHER("Estabelecimento Veterinário");

    private final String displayName;

    EstablishmentType(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    public static EstablishmentType fromString(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "CLINIC", "CLINICA", "CLÍNICA" -> CLINIC;
            case "HOSPITAL" -> HOSPITAL;
            case "OFFICE", "CONSULTORIO", "CONSULTÓRIO" -> OFFICE;
            case "PET_SHOP_VET", "PETSHOP_VET", "PET_SHOP" -> PET_SHOP_VET;
            case "EMERGENCY_CENTER", "PRONTO_SOCORRO", "EMERGENCY" -> EMERGENCY_CENTER;
            case "OTHER", "OUTRO", "OUTROS" -> OTHER;
            default -> throw new IllegalArgumentException("Invalid establishment type: " + value);
        };
    }
}
