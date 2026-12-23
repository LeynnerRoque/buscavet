package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.Vet;

import java.util.List;
import java.util.Optional;

public interface VetRepository {
    List<Vet> listAllVets();

    Optional<Vet> findById(long id);

    boolean existsByCrmvOrEmail(String crmv, String email);

    boolean existsByCrmvOrEmailExcludingId(String crmv, String email, long id);

    Vet save(Vet vet);

    Vet update(Vet vet);

    boolean deleteById(long id);
}
