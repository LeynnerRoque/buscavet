package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.ServiceRequestStatus;

import java.time.Instant;

public record ServiceRequestEvent(
        Long id,
        Long requestId,
        ServiceRequestStatus previousStatus,
        ServiceRequestStatus newStatus,
        Long actorAccountId,
        String actorRole,
        String actorName,
        String note,
        Instant createdAt
) {}
