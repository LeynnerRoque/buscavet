package br.com.buscavet.application.service;

import br.com.buscavet.application.dto.GeocodingResponse;
import br.com.buscavet.application.exception.LocationNotFoundException;
import br.com.buscavet.domain.model.GeocodedLocation;
import br.com.buscavet.domain.repository.GeocodingProvider;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@ApplicationScoped
public class GeocodingService {
    private static final int MAX_QUERY_LENGTH = 200;
    private static final long CACHE_TTL_SECONDS = 1800L;
    private static final int MAX_CACHE_ENTRIES = 2000;

    private final GeocodingProvider geocodingProvider;
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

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

        String cacheKey = normalizedQuery.toLowerCase(Locale.ROOT);
        CacheEntry cached = cache.get(cacheKey);
        long nowEpoch = Instant.now().getEpochSecond();
        if (cached != null && cached.expiresAtEpoch > nowEpoch) {
            return cached.response;
        }

        GeocodedLocation location = geocodingProvider.search(normalizedQuery);
        if (location == null) {
            throw new LocationNotFoundException();
        }
        GeocodingResponse response = new GeocodingResponse(location.latitude(), location.longitude(), location.displayName());
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.entrySet().removeIf(entry -> entry.getValue().expiresAtEpoch <= nowEpoch);
            if (cache.size() >= MAX_CACHE_ENTRIES) {
                cache.clear();
            }
        }
        cache.put(cacheKey, new CacheEntry(response, nowEpoch + CACHE_TTL_SECONDS));
        return response;
    }

    private record CacheEntry(GeocodingResponse response, long expiresAtEpoch) {}
}
