package com.marianciuc.nexifly.logistic.routing;

import java.util.ArrayList;
import java.util.List;

/**
 * Google-encoded polyline, precision 1e5 — the encoding GraphHopper returns when {@code points_encoded=true}.
 */
public final class PolylineCodec {

    private static final double PRECISION = 1e5;

    private PolylineCodec() {
    }

    public static List<GeoPoint> decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return List.of();
        }
        List<GeoPoint> path = new ArrayList<>();
        int[] index = {0};
        int lat = 0;
        int lng = 0;
        while (index[0] < encoded.length()) {
            lat += delta(encoded, index);
            lng += delta(encoded, index);
            path.add(new GeoPoint(lat / PRECISION, lng / PRECISION));
        }
        return List.copyOf(path);
    }

    private static int delta(String encoded, int[] index) {
        int result = 0;
        int shift = 0;
        int b;
        do {
            if (index[0] >= encoded.length()) {
                throw new IllegalArgumentException("truncated polyline");
            }
            b = encoded.charAt(index[0]++) - 63;
            result |= (b & 0x1f) << shift;
            shift += 5;
            if (shift > 32) {
                throw new IllegalArgumentException("polyline chunk too long");
            }
        } while (b >= 0x20);
        return (result & 1) != 0 ? ~(result >> 1) : (result >> 1);
    }
}
