package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.GeocodingResponse;
import br.com.buscavet.application.exception.LocationNotFoundException;
import br.com.buscavet.domain.model.templates.GeocodedLocation;
import br.com.buscavet.domain.repository.GeocodingProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

@ApplicationScoped
public class GeocodingService {
    private static final int MAX_QUERY_LENGTH = 200;

    private final GeocodingProvider geocodingProvider;

    @Inject
    public GeocodingService(GeocodingProvider geocodingProvider) {
        this.geocodingProvider = geocodingProvider;
    }

    public GeocodingResponse search(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("Search query is required");
        }
        String normalizedQuery = query.trim();
        if (normalizedQuery.length() > MAX_QUERY_LENGTH) {
            throw new IllegalArgumentException("Search query must contain at most 200 characters");
        }
        GeocodedLocation location = geocodingProvider.search(normalizedQuery);
        if (location == null) {
            throw new LocationNotFoundException();
        }
        return new GeocodingResponse(location.latitude(), location.longitude(), location.displayName());
    }
}
