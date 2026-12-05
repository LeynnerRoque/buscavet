package br.com.buscavet.domain.model;

import java.time.Instant;

public record ServiceRequestItem(
        Long id,
        Long vetProfileId,
        String tutorName,
        String petName,
        String petSpecies,
        String serviceType,
        String insuranceName,
        String notes,
        String status,
        Instant requestedAt
) {}