package br.com.buscavet.domain.port;

import java.time.Instant;

/**
 * Replaceable routing / travel estimation port.
 * Default implementation uses Haversine straight-line distance with an explicit conservative urban factor
 * and always marks the output as approximate until an external road-routing adapter is configured.
 */
public interface TravelEstimatorPort {
    TravelEstimate estimate(double originLat, double originLng, double destinationLat, double destinationLng, Instant now);

    record TravelEstimate(
            double distanceKm,
            int estimatedDurationMinutes,
            Instant etaAt,
            String estimationMethod,
            boolean approximate
    ) {}
}
