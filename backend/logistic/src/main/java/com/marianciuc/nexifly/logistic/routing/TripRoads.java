package com.marianciuc.nexifly.logistic.routing;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.DriverLegGeometry;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.LegGeometry;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.RunGeometry;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.TripGeometry;

/**
 * Turns ordered stops into per-leg polylines. One GraphHopper {@code /route} per leg so a failed leg falls back to
 * the straight chord and the depot legs stay distinguishable from the stop-to-stop legs.
 */
final class TripRoads {

    static final String OUTBOUND = "outbound";
    static final String BETWEEN = "between";
    static final String RETURN = "return";

    /** Shorter than this and the leg is the two endpoints — no request. */
    private static final double SAME_POINT_M = 30;

    /**
     * Stop waiting and return the legs already drawn. The rest become straight chords, so a slow GraphHopper does
     * not hold the planner map open. One HTTP call is itself capped by the client timeout.
     */
    static final Duration BUDGET = Duration.ofSeconds(4);

    record LoadedTrip(String id, String profile, GeoPoint depot, List<GeoPoint> stops) {
    }

    private record LegEnds(String kind, GeoPoint from, GeoPoint to) {
    }

    private TripRoads() {
    }

    static RunGeometry trace(List<LoadedTrip> trips, RoadGeometry roads, Executor executor) {
        List<List<LegEnds>> planned = new ArrayList<>();
        List<CompletableFuture<LegGeometry>> futures = new ArrayList<>();
        for (LoadedTrip trip : trips) {
            List<LegEnds> legs = ends(trip.depot(), trip.stops());
            planned.add(legs);
            for (LegEnds leg : legs) {
                futures.add(CompletableFuture.supplyAsync(() -> traceOne(trip.profile(), leg, roads), executor));
            }
        }
        long deadline = System.nanoTime() + BUDGET.toNanos();
        List<TripGeometry> out = new ArrayList<>();
        int cursor = 0;
        for (int i = 0; i < trips.size(); i++) {
            List<LegEnds> legs = planned.get(i);
            List<LegGeometry> drawn = new ArrayList<>();
            for (LegEnds leg : legs) {
                drawn.add(await(futures.get(cursor++), leg, deadline));
            }
            LoadedTrip trip = trips.get(i);
            out.add(new TripGeometry(trip.id(), trip.profile(), List.copyOf(drawn)));
        }
        return new RunGeometry(List.copyOf(out));
    }

    static DriverLegGeometry driverLeg(String profile, GeoPoint from, GeoPoint to, RoadGeometry roads) {
        LegGeometry leg = traceOne(profile, new LegEnds(BETWEEN, from, to), roads);
        return new DriverLegGeometry(leg.road(), leg.points());
    }

    private static LegGeometry await(CompletableFuture<LegGeometry> future, LegEnds leg, long deadline) {
        try {
            if (!future.isDone()) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return chord(leg);
                }
                return future.get(left, TimeUnit.NANOSECONDS);
            }
            return future.get();
        } catch (TimeoutException e) {
            return chord(leg);
        } catch (ExecutionException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return chord(leg);
        }
    }

    private static LegGeometry traceOne(String profile, LegEnds leg, RoadGeometry roads) {
        if (GeoPoint.haversineMeters(leg.from(), leg.to()) < SAME_POINT_M) {
            return new LegGeometry(leg.kind(), true, List.of(leg.from(), leg.to()));
        }
        try {
            return roads.road(profile, leg.from(), leg.to())
                    .filter(points -> points.size() >= 2)
                    .map(points -> new LegGeometry(leg.kind(), true, points))
                    .orElseGet(() -> chord(leg));
        } catch (RuntimeException e) {
            return chord(leg);
        }
    }

    private static LegGeometry chord(LegEnds leg) {
        return new LegGeometry(leg.kind(), false, List.of(leg.from(), leg.to()));
    }

    private static List<LegEnds> ends(GeoPoint depot, List<GeoPoint> stops) {
        if (stops.isEmpty()) {
            return List.of();
        }
        List<LegEnds> legs = new ArrayList<>();
        GeoPoint first = stops.get(0);
        GeoPoint last = stops.get(stops.size() - 1);
        if (depot != null) {
            legs.add(new LegEnds(OUTBOUND, depot, first));
        }
        for (int i = 0; i < stops.size() - 1; i++) {
            legs.add(new LegEnds(BETWEEN, stops.get(i), stops.get(i + 1)));
        }
        if (depot != null) {
            legs.add(new LegEnds(RETURN, last, depot));
        }
        return legs;
    }
}
