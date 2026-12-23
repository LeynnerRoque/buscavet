package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.VetAccount;

import java.util.Optional;

public interface VetAccountRepository {
    Optional<VetAccount> findById(Long id);
    Optional<VetAccount> findByEmail(String email);
    Optional<VetAccount> findByProviderAndSubject(String provider, String subject);
    VetAccount save(VetAccount account);
}