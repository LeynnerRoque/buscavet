package br.com.buscavet.domain.repository;

import br.com.buscavet.domain.model.templates.GeocodedLocation;

public interface GeocodingProvider {
    GeocodedLocation search(String query);
}
