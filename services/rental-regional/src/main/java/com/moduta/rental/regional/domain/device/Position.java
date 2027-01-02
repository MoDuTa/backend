package com.moduta.rental.regional.domain.device;

import java.math.BigDecimal;

public record Position(BigDecimal latitude, BigDecimal longitude) {

    private static final double EARTH_RADIUS_M = 6_371_000;

    /** {@code to}까지의 거리(m) */
    public double distanceTo(Position to) {
        double fromLatitude = Math.toRadians(latitude.doubleValue());
        double toLatitude = Math.toRadians(to.latitude.doubleValue());
        double latitudeGap = toLatitude - fromLatitude;
        double longitudeGap = Math.toRadians(to.longitude.doubleValue() - longitude.doubleValue());
        double haversine = Math.pow(Math.sin(latitudeGap / 2), 2)
                + Math.cos(fromLatitude) * Math.cos(toLatitude) * Math.pow(Math.sin(longitudeGap / 2), 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1, Math.sqrt(haversine)));
    }
}
