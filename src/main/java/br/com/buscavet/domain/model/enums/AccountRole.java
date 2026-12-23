package br.com.buscavet.domain.model.enums;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public enum AccountRole {
    TUTOR,
    VETERINARIAN;

    public static AccountRole fromStringOrDefault(String raw, AccountRole fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        for (AccountRole role : values()) {
            if (role.name().equals(normalized)) {
                return role;
            }
        }
        return fallback;
    }

    public static Set<AccountRole> parseRoles(String serialized) {
        if (serialized == null || serialized.isBlank()) {
            return Set.of(VETERINARIAN);
        }
        Set<AccountRole> parsed = Arrays.stream(serialized.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .map(s -> fromStringOrDefault(s, null))
                .filter(r -> r != null)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return parsed.isEmpty() ? Set.of(VETERINARIAN) : Set.copyOf(parsed);
    }

    public static String serializeRoles(Set<AccountRole> roles) {
        if (roles == null || roles.isEmpty()) {
            return VETERINARIAN.name();
        }
        return roles.stream()
                .map(Enum::name)
                .distinct()
                .sorted()
                .collect(Collectors.joining(","));
    }
}
