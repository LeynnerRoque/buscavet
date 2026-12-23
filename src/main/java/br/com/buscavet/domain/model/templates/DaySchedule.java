package br.com.buscavet.domain.model.templates;

import java.time.DayOfWeek;

public record DaySchedule(
        DayOfWeek dayOfWeek,
        boolean enabled,
        String startTime,
        String endTime
) {
    public DaySchedule {
        if (dayOfWeek == null) {
            throw new IllegalArgumentException("dayOfWeek is required");
        }
        startTime = enabled ? normalizeTime(startTime, "08:00") : null;
        endTime = enabled ? normalizeTime(endTime, "18:00") : null;
    }

    private static String normalizeTime(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        String trimmed = value.trim();
        if (!trimmed.matches("^([01]\\d|2[0-3]):[0-5]\\d$")) {
            throw new IllegalArgumentException("Invalid time format (expected HH:mm): " + value);
        }
        return trimmed;
    }
}