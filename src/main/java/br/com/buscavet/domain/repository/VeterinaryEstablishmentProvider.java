package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.VeterinaryEstablishment;

import java.util.List;

public interface VeterinaryEstablishmentProvider {
    List<VeterinaryEstablishment> findWithinBounds(GeoBounds bounds);
}
