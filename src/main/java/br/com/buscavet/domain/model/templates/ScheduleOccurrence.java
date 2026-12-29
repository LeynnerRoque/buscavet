package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.ScheduleOccurrenceType;

import java.time.Instant;

public record ScheduleOccurrence(
        Long id,
        Long serviceRequestId,
        Long actorAccountId,
        String actorRole,
        ScheduleOccurrenceType occurrenceType,
        String reason,
        Long hoursBeforeAppointment,
        Instant occurredAt
) {}
