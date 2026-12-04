package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.GeoBounds;
import br.com.buscavet.domain.model.VeterinaryEstablishment;

import java.util.List;

public interface VeterinaryEstablishmentProvider {
    List<VeterinaryEstablishment> findWithinBounds(GeoBounds bounds);
}
