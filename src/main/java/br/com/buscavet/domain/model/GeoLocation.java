package br.com.buscavet.domain.model;

public record GeoLocation(double latitude, double longitude) {
    public GeoLocation {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Invalid geographic coordinates");
        }
    }
}
