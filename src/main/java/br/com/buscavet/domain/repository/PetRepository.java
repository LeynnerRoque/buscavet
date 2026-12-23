package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.Pet;

import java.util.List;
import java.util.Optional;

public interface PetRepository {
    List<Pet> findByTutorAccountId(Long tutorAccountId);
    long countByTutorAccountId(Long tutorAccountId);
    Optional<Pet> findByIdAndTutorAccountId(Long id, Long tutorAccountId);
    Pet save(Pet pet);
    boolean deleteByIdAndTutorAccountId(Long id, Long tutorAccountId);
}
