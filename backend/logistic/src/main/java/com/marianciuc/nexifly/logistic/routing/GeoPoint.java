package com.marianciuc.nexifly.logistic.routing;

/** WGS-84 point; equality on 5 decimals (~1 m) to deduplicate matrix locations (vault 21 §3.4). */
public record GeoPoint(double lat, double lng) {

    public GeoPoint rounded() {
        return new GeoPoint(Math.round(lat * 1e5) / 1e5, Math.round(lng * 1e5) / 1e5);
    }

    public static double haversineMeters(GeoPoint a, GeoPoint b) {
        double r = 6_371_000;
        double dLat = Math.toRadians(b.lat - a.lat);
        double dLng = Math.toRadians(b.lng - a.lng);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * r * Math.asin(Math.min(1, Math.sqrt(h)));
    }
}
