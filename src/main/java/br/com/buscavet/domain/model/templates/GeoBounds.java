package br.com.buscavet.domain.model.templates;

public record GeoBounds(double south, double west, double north, double east) {
    public GeoBounds {
        if (!Double.isFinite(south) || !Double.isFinite(west)
                || !Double.isFinite(north) || !Double.isFinite(east)) {
            throw new IllegalArgumentException("Bounding box coordinates must be finite numbers");
        }
        if (south < -90 || north > 90 || west < -180 || east > 180) {
            throw new IllegalArgumentException("Bounding box coordinates are outside valid ranges");
        }
        if (south >= north) {
            throw new IllegalArgumentException("south latitude must be less than north latitude");
        }
        if (west >= east) {
            throw new IllegalArgumentException("west longitude must be less than east longitude");
        }
    }

    public double latitudeSpan() {
        return north - south;
    }

    public double longitudeSpan() {
        return east - west;
    }

    public GeoLocation center() {
        return new GeoLocation((south + north) / 2.0, (west + east) / 2.0);
    }
}
