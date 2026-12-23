package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.VetProfile;

import java.util.List;
import java.util.Optional;

public interface VetProfileRepository {
    List<VetProfile> findAll();
    Optional<VetProfile> findProfileById(Long id);
    Optional<VetProfile> findByAccountId(Long accountId);
    VetProfile save(VetProfile profile);
    boolean deleteById(Long id);
    boolean deleteByAccountId(Long accountId);
}