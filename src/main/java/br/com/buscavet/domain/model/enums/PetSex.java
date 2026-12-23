package br.com.buscavet.domain.model.enums;

import java.util.Locale;

public enum PetSex {
    MALE,
    FEMALE,
    UNKNOWN;

    public static PetSex parseOptional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (PetSex sex : values()) {
            if (sex.name().equals(normalized)) {
                return sex;
            }
        }
        throw new IllegalArgumentException("Sexo inválido: " + raw);
    }
}
