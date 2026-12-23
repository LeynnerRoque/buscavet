package br.com.buscavet.domain.model.enums;

import java.util.Locale;

public enum PetSpecies {
    DOG,
    CAT,
    BIRD,
    REPTILE,
    RODENT,
    FISH,
    OTHER;

    public static PetSpecies parseRequired(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("A espécie do animal é obrigatória");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (PetSpecies species : values()) {
            if (species.name().equals(normalized)) {
                return species;
            }
        }
        throw new IllegalArgumentException("Espécie inválida: " + raw);
    }
}
