package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.TravelStatus;

import java.time.Instant;

public record ServiceTravelSession(
        Long id,
        Long requestId,
        Long vetProfileId,
        Long vetAccountId,
        TravelStatus status,
        boolean sharingActive,
        Double originLat,
        Double originLng,
        Double destinationLat,
        Double destinationLng,
        Double currentLat,
        Double currentLng,
        Double estimatedDistanceKm,
        Integer estimatedDurationMinutes,
        Instant etaAt,
        String estimationMethod,
        boolean approximate,
        Instant startedAt,
        Instant arrivedAt,
        Instant lastUpdatedAt,
        Instant endedAt
) {}
