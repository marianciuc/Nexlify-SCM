package com.marianciuc.nexifly.logistic.routing;

import java.util.List;

import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;

/**
 * Fallback matrix (vault 21 §3.4 p.5): great-circle distance × 1.3 at 60 km/h (van / car profile) or 50 km/h
 * (truck profiles). Used when GraphHopper is not configured (profile {@code local}) or unavailable.
 * The speeds are configurable ({@code logistics.routing.fallback-*-kmh}): the spec values are urban averages that
 * make every intercity D+1 route infeasible in a 10 h shift on a stand without GraphHopper.
 */
public class HaversineMatrixProvider implements DistanceMatrixProvider {

    public static final double DETOUR_FACTOR = 1.3;

    private final double vanKmh;
    private final double truckKmh;

    public HaversineMatrixProvider() {
        this(60, 50);
    }

    public HaversineMatrixProvider(double vanKmh, double truckKmh) {
        this.vanKmh = vanKmh;
        this.truckKmh = truckKmh;
    }

    @Override
    public DistanceMatrix matrix(String profile, List<GeoPoint> points) {
        int n = points.size();
        double[][] dist = new double[n][n];
        double[][] time = new double[n][n];
        double speed = speedMps(profile, vanKmh, truckKmh);
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                if (i == j) {
                    continue;
                }
                double d = GeoPoint.haversineMeters(points.get(i), points.get(j)) * DETOUR_FACTOR;
                dist[i][j] = d;
                time[i][j] = d / speed;
            }
        }
        return new DistanceMatrix(dist, time, MatrixSource.FALLBACK);
    }

    static double speedMps(String profile) {
        return speedMps(profile, 60, 50);
    }

    static double speedMps(String profile, double vanKmh, double truckKmh) {
        double kmh = profile != null && (profile.equals("car") || profile.equals("van")) ? vanKmh : truckKmh;
        return kmh / 3.6;
    }
}
