package br.com.buscavet.domain.model;

import java.time.Instant;
import java.time.LocalDate;

public record Pet(
        Long id,
        Long tutorAccountId,
        String name,
        PetSpecies species,
        String breed,
        PetSex sex,
        LocalDate birthDate,
        String approximateAge,
        PetSize size,
        String photoUrl,
        String notes,
        Instant createdAt,
        Instant updatedAt
) {}
