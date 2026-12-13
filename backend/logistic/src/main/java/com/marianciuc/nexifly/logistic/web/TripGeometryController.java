package com.marianciuc.nexifly.logistic.web;

import com.marianciuc.nexifly.logistic.carrier.CarrierScopeResolver;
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
    private final CarrierScopeResolver resolver;

    public TripGeometryController(RouteGeometryService geometry, CarrierScopeResolver resolver) {
        this.geometry = geometry;
        this.resolver = resolver;
    }

    @GetMapping("/api/v1/logistics/planning/runs/{runId}/geometry")
    @PreAuthorize(Roles.FLEET)
    public RunGeometry run(@PathVariable String runId) {
        // WS-6: the caller's own carrier (platform or partner); a run of another carrier is 404
        return geometry.forRun(resolver.current().carrierId(), runId);
    }

    @GetMapping("/api/v1/logistics/driver/trip/leg")
    @PreAuthorize(Roles.DRIVER)
    public DriverLegGeometry driverLeg() {
        return geometry.forCurrentDriver();
    }
}
