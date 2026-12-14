package com.marianciuc.nexifly.logistic.routing;

import java.util.List;

/** Road distance/time between points for a routing profile (`car`, `truck`, …). */
public interface DistanceMatrixProvider {

    DistanceMatrix matrix(String profile, List<GeoPoint> points);
}
