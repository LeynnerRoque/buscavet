package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.TutorProfile;

import java.util.Optional;

public interface TutorProfileRepository {
    Optional<TutorProfile> findByAccountId(Long accountId);
    TutorProfile save(TutorProfile profile);
}
