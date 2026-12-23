package br.com.buscavet.domain.model.enums;

import java.util.Locale;

public enum PetSize {
    SMALL,
    MEDIUM,
    LARGE,
    GIANT;

    public static PetSize parseOptional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (PetSize size : values()) {
            if (size.name().equals(normalized)) {
                return size;
            }
        }
        throw new IllegalArgumentException("Porte inválido: " + raw);
    }
}
