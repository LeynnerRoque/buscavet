package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.GeocodedLocation;

public interface GeocodingProvider {
    GeocodedLocation search(String query);
}
