package br.com.buscavet.domain.model.templates;

import br.com.buscavet.domain.model.enums.PetSex;
import br.com.buscavet.domain.model.enums.PetSize;
import br.com.buscavet.domain.model.enums.PetSpecies;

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
