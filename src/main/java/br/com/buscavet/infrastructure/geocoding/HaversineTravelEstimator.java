package br.com.buscavet.infrastructure.geocoding;

import br.com.buscavet.domain.port.TravelEstimatorPort;
import br.com.buscavet.domain.service.DistanceCalculator;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Instant;

/**
 * Honest straight-line + conservative urban factor estimator.
 * Never fabricates live traffic or claims road-network precision; explicitly flags approximate = true.
 */
@ApplicationScoped
public class HaversineTravelEstimator implements TravelEstimatorPort {
    private static final double URBAN_DETOUR_FACTOR = 1.32;
    private static final double CONSERVATIVE_URBAN_KMH = 26.0;
    private static final int PREP_OVERHEAD_MINUTES = 5;

    @Override
    public TravelEstimate estimate(double originLat, double originLng, double destinationLat, double destinationLng, Instant now) {
        double straightKm = DistanceCalculator.haversineKm(originLat, originLng, destinationLat, destinationLng);
        double roundedKm = Math.round(straightKm * 100.0) / 100.0;
        double effectiveKm = straightKm * URBAN_DETOUR_FACTOR;
        int minutes = Math.max(3, (int) Math.round((effectiveKm / CONSERVATIVE_URBAN_KMH) * 60.0) + PREP_OVERHEAD_MINUTES);
        Instant base = now != null ? now : Instant.now();
        return new TravelEstimate(
                roundedKm,
                minutes,
                base.plusSeconds(minutes * 60L),
                "HAVERSINE_ESTIMATE",
                true
        );
    }
}
