package com.food.location;

public final class Geo {
    private Geo() {}
    public record Point(double lat, double lng) {}

    public static double km(Point a, Point b) {
        double dLat = Math.toRadians(b.lat() - a.lat()), dLng = Math.toRadians(b.lng() - a.lng());
        double h = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(Math.toRadians(a.lat()))
            * Math.cos(Math.toRadians(b.lat())) * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * 6371 * Math.asin(Math.sqrt(h));
    }
    /** Simple city estimate at 20 km/h. */
    public static long travelSeconds(Point a, Point b) { return Math.round(km(a, b) / 20.0 * 3600); }
}
