package br.com.buscavet.domain.model.templates;

import java.time.Instant;

public record VetScheduleBlock(
        Long id,
        Long vetProfileId,
        Long vetAccountId,
        Instant startAt,
        Instant endAt,
        boolean allDay,
        String reason,
        Instant createdAt
) {}
