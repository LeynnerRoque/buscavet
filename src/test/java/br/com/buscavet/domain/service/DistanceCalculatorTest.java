package br.com.buscavet.domain.service;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.GeoLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DistanceCalculatorTest {
    @Test
    void computesZeroForIdenticalLocations() {
        GeoLocation point = new GeoLocation(-22.9056, -47.0608);
        assertEquals(0.0, DistanceCalculator.haversineKm(point, point), 1e-9);
    }

    @Test
    void computesCampinasToSaoPauloDistance() {
        double km = DistanceCalculator.haversineKm(-22.9056, -47.0608, -23.5505, -46.6333);
        assertTrue(km > 82.0 && km < 87.0);
    }

    @Test
    void computesBoundingBoxFor2KmRadius() {
        GeoLocation origin = new GeoLocation(-22.9056, -47.0608);
        GeoBounds bounds = DistanceCalculator.boundingBoxAround(origin, 2.0);
        assertTrue(bounds.south() < origin.latitude() && bounds.north() > origin.latitude());
        assertTrue(bounds.west() < origin.longitude() && bounds.east() > origin.longitude());
        assertThrows(IllegalArgumentException.class, () -> DistanceCalculator.boundingBoxAround(origin, 0));
    }
}
