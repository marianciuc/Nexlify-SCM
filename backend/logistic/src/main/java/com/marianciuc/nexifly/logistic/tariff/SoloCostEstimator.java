package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.load.VehicleTypeSelector;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.planning.HoursOfServiceCheck;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import org.springframework.stereotype.Component;

/**
 * C_solo of one shipment (vault 21 §7, vault 38 §2): smallest feasible vehicle type, nearest depot,
 * depot → pickup → drop-off → depot; time = driving + loading (15 + 2·HU) + unloading (10 + 2·HU) + check-in and
 * seal (2 min per stop) + mandatory breaks (45 min after every 4.5 h of driving, {@link HoursOfServiceCheck});
 * breaks are paid as shift time.
 */
@Component
public class SoloCostEstimator {

    private final RoutingService routing;

    public SoloCostEstimator(RoutingService routing) {
        this.routing = routing;
    }

    public static final double CHECK_IN_MIN_PER_STOP = 2;

    /**
     * @param serviceMinutes   loading + unloading + check-in
     * @param withinDailyLimits driving ≤ 9 h and shift ≤ 13 h (otherwise the solo trip needs a second day)
     */
    public record Estimate(VehicleTypeEn type, DepotEn depot, double km, double driveMinutes, double serviceMinutes,
                           BigDecimal cost, double loadMinutes, double unloadMinutes, double checkInMinutes,
                           double breakMinutes, boolean withinDailyLimits, MatrixSource matrixSource) {
        public double totalMinutes() {
            return driveMinutes + serviceMinutes + breakMinutes;
        }
    }

    /** Time and cost of the trip for given legs (km, driving minutes) — shared by the quote and T-LOGX-01. */
    public static Estimate compose(VehicleTypeEn type, DepotEn depot, int huCount, double[] legKm, double[] legMin,
                                   MatrixSource source) {
        double km = 0;
        double drive = 0;
        double[] legS = new double[legMin.length];
        for (int i = 0; i < legMin.length; i++) {
            km += legKm[i];
            drive += legMin[i];
            legS[i] = legMin[i] * 60;
        }
        double load = 15 + 2.0 * huCount;
        double unload = 10 + 2.0 * huCount;
        double checkIn = 2 * CHECK_IN_MIN_PER_STOP;
        HoursOfServiceCheck.Rules rules = HoursOfServiceCheck.Rules.eu561();
        double breaks = HoursOfServiceCheck.breaksForLegs(legS, rules) * rules.breakS() / 60;
        double total = drive + load + unload + checkIn + breaks;
        boolean within = drive * 60 <= rules.maxDrivingS() && total * 60 <= rules.maxShiftS();
        BigDecimal cost = TariffCalculator.cost(type, round1(km), total);
        return new Estimate(type, depot, round1(km), drive, load + unload + checkIn, cost, load, unload, checkIn,
                breaks, within, source);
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
        return compose(type, depot, huCount,
                new double[]{matrix.km(0, 1), matrix.km(1, 2), matrix.km(2, 0)},
                new double[]{matrix.minutes(0, 1), matrix.minutes(1, 2), matrix.minutes(2, 0)}, matrix.source());
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
