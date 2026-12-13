package com.marianciuc.nexifly.logistic.routing;

import java.util.List;
import java.util.Optional;

/** One road polyline between two points. Empty when GraphHopper is off, paused, or the leg failed. */
public interface RoadGeometry {

    Optional<List<GeoPoint>> road(String profile, GeoPoint from, GeoPoint to);
}
