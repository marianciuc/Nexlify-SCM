package com.marianciuc.nexifly.logistic.routing;

import java.util.List;

/** JSON for the map. Geometry is display-only and is not an input to planned kilometres. */
public final class RoadGeometryDtos {

    private RoadGeometryDtos() {
    }

    public record RunGeometry(List<TripGeometry> trips) {
    }

    public record TripGeometry(String id, String profile, List<LegGeometry> legs) {
    }

    /** {@code kind} is outbound (depot → first stop), between (stop → stop) or return (last stop → depot). */
    public record LegGeometry(String kind, boolean road, List<GeoPoint> points) {
    }

    /** The driver's current leg. {@code road=false} means the client should draw the straight chord. */
    public record DriverLegGeometry(boolean road, List<GeoPoint> points) {
    }
}
