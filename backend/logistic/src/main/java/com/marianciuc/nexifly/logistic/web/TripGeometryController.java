package com.marianciuc.nexifly.logistic.web;

import com.marianciuc.nexifly.logistic.common.Roles;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.DriverLegGeometry;
import com.marianciuc.nexifly.logistic.routing.RoadGeometryDtos.RunGeometry;
import com.marianciuc.nexifly.logistic.routing.RouteGeometryService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Road polylines for the planner map and the driver map. The browser never calls GraphHopper; both paths go through
 * the gateway like the rest of {@code /api/v1/logistics/**}.
 */
@RestController
public class TripGeometryController {

    private final RouteGeometryService geometry;

    public TripGeometryController(RouteGeometryService geometry) {
        this.geometry = geometry;
    }

    @GetMapping("/api/v1/logistics/planning/runs/{runId}/geometry")
    @PreAuthorize(Roles.LOGISTICS)
    public RunGeometry run(@PathVariable String runId) {
        return geometry.forRun(runId);
    }

    @GetMapping("/api/v1/logistics/driver/trip/leg")
    @PreAuthorize(Roles.DRIVER)
    public DriverLegGeometry driverLeg() {
        return geometry.forCurrentDriver();
    }
}
