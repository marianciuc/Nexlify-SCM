package com.marianciuc.nexifly.logistic.tariff;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.marianciuc.nexifly.commons.error.ValidationException;
import com.marianciuc.nexifly.logistic.crew.CrewRatesService;
import com.marianciuc.nexifly.logistic.domain.DepotEn;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.VehicleTypeEn;
import com.marianciuc.nexifly.logistic.load.LoadResult;
import com.marianciuc.nexifly.logistic.load.VehicleTypeSelector;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import com.marianciuc.nexifly.logistic.planning.HoursOfServiceCheck;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.RoutingService;
import org.springframework.stereotype.Component;

/**
 * C_solo of one shipment (vault 21 §7, vault 38 §2): smallest feasible vehicle type, nearest depot,
 * depot → pickup → drop-off → depot; time = driving + loading (15 + 2·HU) + unloading (10 + 2·HU) + check-in and
 * seal (2 min per stop) + mandatory breaks (45 min after every 4.5 h of driving, {@link HoursOfServiceCheck});
 * breaks are paid as shift time. A trip over the solo day (driving &gt; 9 h or shift &gt; 13 h) is priced with the
 * cheapest feasible EU 561 remedy of {@link CrewPlanner} — extended day, overnight rest (rest not paid, overnight
 * allowance added) or double crew (second driver added) at the carrier's editable crew rates
 * ({@link CrewRatesService}); none feasible → {@code HOURS_OF_SERVICE_INFEASIBLE}.
 */
@Component
public class SoloCostEstimator {

    private final RoutingService routing;
    private final CrewRatesService crewRates;

    public SoloCostEstimator(RoutingService routing, CrewRatesService crewRates) {
        this.routing = routing;
        this.crewRates = crewRates;
    }

    public static final double CHECK_IN_MIN_PER_STOP = 2;

    /**
     * @param serviceMinutes    loading + unloading + check-in
     * @param withinDailyLimits driving ≤ 9 h and shift ≤ 13 h (otherwise a crew remedy is priced, see {@code crewMode})
     * @param crewMode          SOLO, OVERNIGHT_REST or DOUBLE_CREW
     * @param restMinutes       daily rests on the way (overnight), part of the transit time but not paid
     * @param crewExtraCost     overnight allowances / second driver, included in {@code cost}
     */
    public record Estimate(VehicleTypeEn type, DepotEn depot, double km, double driveMinutes, double serviceMinutes,
                           BigDecimal cost, double loadMinutes, double unloadMinutes, double checkInMinutes,
                           double breakMinutes, boolean withinDailyLimits, MatrixSource matrixSource,
                           CrewMode crewMode, double restMinutes, BigDecimal crewExtraCost) {
        public double totalMinutes() {
            return driveMinutes + serviceMinutes + breakMinutes + restMinutes;
        }
    }

    /**
     * Time and cost of the trip for given legs (km, driving minutes) — shared by the quote and T-LOGX-01; a trip over
     * the solo day is priced with the carrier's crew {@code rates}.
     */
    public static Estimate compose(VehicleTypeEn type, DepotEn depot, int huCount, double[] legKm, double[] legMin,
                                   MatrixSource source, CrewPlanner.Rates rates) {
        Estimate solo = compose(type, depot, huCount, legKm, legMin, source);
        if (solo.withinDailyLimits()) {
            return solo;
        }
        double[] legS = new double[legMin.length];
        for (int i = 0; i < legMin.length; i++) {
            legS[i] = legMin[i] * 60;
        }
        return withCrew(type, depot, solo.km(), legS, solo.driveMinutes(), solo.loadMinutes(), solo.unloadMinutes(),
                solo.checkInMinutes(), source, rates);
    }

    /** Solo day: time, breaks and the daily-limit check (the crew remedy is priced by the public overload). */
    private static Estimate compose(VehicleTypeEn type, DepotEn depot, int huCount, double[] legKm, double[] legMin,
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
                breaks, within, source, CrewMode.SOLO, 0, BigDecimal.ZERO.setScale(2));
    }

    /** Depot → pickup (loading) → drop-off (unloading) → depot under the cheapest feasible crew remedy. */
    private static Estimate withCrew(VehicleTypeEn type, DepotEn depot, double km, double[] legS, double drive,
                                     double load, double unload, double checkIn, MatrixSource source,
                                     CrewPlanner.Rates rates) {
        CrewPlanner.Costs costs = CrewPlanner.Costs.of(type.getRatePerHour(), rates);
        double stopS = CHECK_IN_MIN_PER_STOP * 60;
        List<CrewPlanner.Leg> legs = new ArrayList<>();
        for (int i = 0; i < legS.length - 1; i++) {
            double service = (i == 0 ? load : i == legS.length - 2 ? unload : 0) * 60 + stopS;
            legs.add(new CrewPlanner.Leg(legS[i], 0, Double.MAX_VALUE, service));
        }
        legs.add(CrewPlanner.Leg.toDepot(legS[legS.length - 1]));
        Optional<CrewPlanner.Plan> remedy = CrewPlanner.remedy(0, legs, CrewPlanner.Rules.eu561(), costs);
        CrewPlanner.Plan plan = remedy.orElseThrow(() -> new ValidationException("HOURS_OF_SERVICE_INFEASIBLE",
                "No EU 561 crew plan (solo, overnight rest, double crew) for " + Math.round(drive) + " min of driving"));
        BigDecimal extra = plan.extraCost(costs);
        BigDecimal cost = TariffCalculator.cost(type, km, plan.workS() / 60).add(extra);
        return new Estimate(type, depot, km, drive, load + unload + checkIn, cost, load, unload, checkIn,
                plan.breakS() / 60, false, source, plan.mode(), plan.restS() / 60, extra);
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
                new double[]{matrix.minutes(0, 1), matrix.minutes(1, 2), matrix.minutes(2, 0)}, matrix.source(),
                crewRates.current(depot.getCarrierCompanyId()));
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
