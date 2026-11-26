package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.load.VehicleTypeSelector;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import org.springframework.stereotype.Component;

/**
 * C_solo of one shipment (vault 21 §7): smallest feasible vehicle type, nearest depot,
 * depot → pickup → drop-off → depot, plus service times (pickup 15 + 2·HU min, delivery 10 + 2·HU min).
 */
@Component
public class SoloCostEstimator {

    private final RoutingService routing;

    public SoloCostEstimator(RoutingService routing) {
        this.routing = routing;
    }

    public record Estimate(VehicleTypeEn type, DepotEn depot, double km, double driveMinutes, double serviceMinutes,
                           BigDecimal cost) {
        public double totalMinutes() {
            return driveMinutes + serviceMinutes;
        }
    }

    public Estimate estimate(LoadResult load, int huCount, GeoPoint pickup, GeoPoint dropOff, List<VehicleTypeEn> types,
                             List<DepotEn> depots) {
        VehicleTypeEn type = VehicleTypeSelector.smallest(types, load)
                .orElseThrow(() -> new ValidationException("LOAD_EXCEEDS_FLEET",
                        "No vehicle type can carry " + load.weightKg() + " kg / " + load.floorUnits() / 10.0 + " pallets"));
        DepotEn depot = depots.stream()
                .min(Comparator.comparingDouble(d -> GeoPoint.haversineMeters(new GeoPoint(d.getLat(), d.getLng()), pickup)))
                .orElseThrow(() -> new ValidationException("NO_DEPOT", "The carrier has no depot"));
        GeoPoint base = new GeoPoint(depot.getLat(), depot.getLng());
        var matrix = routing.matrix(type.getProfile(), List.of(base, pickup, dropOff));
        double km = matrix.km(0, 1) + matrix.km(1, 2) + matrix.km(2, 0);
        double drive = matrix.minutes(0, 1) + matrix.minutes(1, 2) + matrix.minutes(2, 0);
        double service = 15 + 2.0 * huCount + 10 + 2.0 * huCount;
        BigDecimal cost = TariffCalculator.cost(type, km, drive + service);
        return new Estimate(type, depot, round1(km), drive, service, cost);
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
