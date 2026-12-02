package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.Vet;

import java.util.List;
import java.util.Optional;

public interface VetRepository {
    List<Vet> listAllVets();

    Optional<Vet> findById(long id);

    boolean existsByCrmvOrEmail(String crmv, String email);

    Vet save(Vet vet);
}
