package com.marianciuc.nexifly.logistic.routing;

/** Geohash encoder (cache cells of {@code distance_cache}: precision 8 ≈ 19 m). */
public final class Geohash {

    private static final char[] BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz".toCharArray();

    private Geohash() {
    }

    public static String encode(double lat, double lng, int precision) {
        double[] latRange = {-90, 90};
        double[] lngRange = {-180, 180};
        StringBuilder hash = new StringBuilder();
        boolean even = true;
        int bit = 0;
        int ch = 0;
        while (hash.length() < precision) {
            double[] range = even ? lngRange : latRange;
            double value = even ? lng : lat;
            double mid = (range[0] + range[1]) / 2;
            if (value >= mid) {
                ch |= 1 << (4 - bit);
                range[0] = mid;
            } else {
                range[1] = mid;
            }
            even = !even;
            if (bit < 4) {
                bit++;
            } else {
                hash.append(BASE32[ch]);
                bit = 0;
                ch = 0;
            }
        }
        return hash.toString();
    }
}
