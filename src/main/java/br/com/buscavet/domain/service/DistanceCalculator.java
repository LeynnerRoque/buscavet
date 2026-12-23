package br.com.buscavet.domain.service;

import br.com.buscavet.domain.model.templates.GeoBounds;
import br.com.buscavet.domain.model.templates.GeoLocation;

public final class DistanceCalculator {
    public static final double EARTH_RADIUS_KM = 6371.0088;
    private static final double KM_PER_DEGREE_LATITUDE = 111.32;

    private DistanceCalculator() {
    }

    public static double haversineKm(GeoLocation first, GeoLocation second) {
        return haversineKm(first.latitude(), first.longitude(), second.latitude(), second.longitude());
    }

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double latDiff = Math.toRadians(lat2 - lat1);
        double lngDiff = Math.toRadians(lng2 - lng1);
        double sinLat = Math.sin(latDiff / 2.0);
        double sinLng = Math.sin(lngDiff / 2.0);
        double a = sinLat * sinLat
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * sinLng * sinLng;
        double clamped = Math.min(1.0, Math.max(0.0, a));
        return 2.0 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(clamped));
    }

    public static GeoBounds boundingBoxAround(GeoLocation origin, double radiusKm) {
        if (!Double.isFinite(radiusKm) || radiusKm <= 0) {
            throw new IllegalArgumentException("radiusKm must be a positive number");
        }
        double latDelta = radiusKm / KM_PER_DEGREE_LATITUDE;
        double cosLat = Math.max(0.01, Math.cos(Math.toRadians(origin.latitude())));
        double lngDelta = radiusKm / (KM_PER_DEGREE_LATITUDE * cosLat);
        return new GeoBounds(
                Math.max(-89.9999, origin.latitude() - latDelta),
                Math.max(-179.9999, origin.longitude() - lngDelta),
                Math.min(89.9999, origin.latitude() + latDelta),
                Math.min(179.9999, origin.longitude() + lngDelta));
    }
}
