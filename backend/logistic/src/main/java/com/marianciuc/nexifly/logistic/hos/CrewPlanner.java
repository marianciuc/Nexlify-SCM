package com.marianciuc.nexifly.logistic.hos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;

/**
 * Remedies for trips that exceed the single-driver daily limits of EU 561/2006 (owner decision: plan instead of
 * rejecting). Pure functions on a chain of driving legs, each followed by a stop with a time window and service.
 * <ul>
 *   <li>{@link CrewMode#SOLO}: one driver, 45 min break after 4.5 h of driving, ≤ 9 h driving, ≤ 13 h shift; the
 *       remedy search may also use an <em>extended day</em> (≤ 10 h driving, at most twice per week) — still solo;</li>
 *   <li>{@link CrewMode#OVERNIGHT_REST}: one driver with daily rests on the way — 11 h, reducible to 9 h at most
 *       3 times per week; each duty day ≤ 13 h spread, ≤ 9 h (10 h) driving; rest time is not paid as work, each
 *       rest costs an overnight allowance ({@link Rates});</li>
 *   <li>{@link CrewMode#DOUBLE_CREW}: multi-manning — ≤ 20 h crew driving within one 21 h duty period (30 h window
 *       minus the 9 h rest); breaks are taken on board while the co-driver drives; the second driver is paid for
 *       the whole duty period.</li>
 * </ul>
 * {@link #remedy} evaluates every candidate deterministically and returns the cheapest feasible one (ties: fewer
 * weekly allowances used, then overnight before double crew). Nothing feasible → empty, the caller rejects.
 * Weekly allowances (extended days, reduced rests) are counted per trip — the driver's week is not known here, so
 * the plan records what it used for the dispatcher.
 */
public final class CrewPlanner {

    private static final double EPS = 1e-6;

    private CrewPlanner() {
    }

    /** Accepted design parameters (seconds). */
    public record Rules(double breakAfterDrivingS, double breakS, double dailyDrivingS, double extendedDrivingS,
                        int maxExtendedDays, double dailySpreadS, double regularRestS, double reducedRestS,
                        int maxReducedRests, double weeklyDrivingS, double crewDrivingS, double crewSpreadS,
                        double targetShiftS) {

        public static Rules eu561() {
            return eu561(10, 13);
        }

        public static Rules eu561(double targetShiftHours, double maxShiftHours) {
            return new Rules(4.5 * 3600, 45 * 60, 9 * 3600, 10 * 3600, 2, maxShiftHours * 3600, 11 * 3600,
                    9 * 3600, 3, 56 * 3600, 20 * 3600, 21 * 3600, targetShiftHours * 3600);
        }
    }

    /**
     * Editable crew rates (PLN net; owner decision: parameters, not constants): a lump sum per daily rest away from
     * the depot (diet + overnight allowance + secured parking), the hourly cost of the second driver and the overtime
     * factor applied above the target shift. Values come from the carrier's settings ({@code crew_rates}) or the
     * {@code nexlify.logistic.crew.*} defaults; this package only computes with them.
     */
    public record Rates(BigDecimal overnightAllowance, BigDecimal secondDriverPerHour, BigDecimal overtimeFactor) {

        public Rates {
            if (overnightAllowance == null || secondDriverPerHour == null || overtimeFactor == null) {
                throw new IllegalArgumentException("Crew rates must not be null");
            }
            if (overnightAllowance.signum() < 0 || secondDriverPerHour.signum() < 0) {
                throw new IllegalArgumentException("Crew rates must not be negative");
            }
            if (overtimeFactor.compareTo(BigDecimal.ONE) < 0) {
                throw new IllegalArgumentException("Overtime factor must be at least 1");
            }
        }

        /** Overtime minutes expressed as extra paid minutes at the base rate: overtime × (factor − 1). */
        public double overtimePremiumMinutes(double overtimeMinutes) {
            return overtimeMinutes <= 0 ? 0
                    : overtimeFactor.subtract(BigDecimal.ONE).doubleValue() * overtimeMinutes;
        }
    }

    /**
     * Crew economics of one vehicle: {@code ratePerHour} of the vehicle type (driver + vehicle) and the carrier's
     * {@link Rates}.
     */
    public record Costs(BigDecimal ratePerHour, Rates rates) {

        public static Costs of(BigDecimal ratePerHour, Rates rates) {
            return new Costs(ratePerHour, rates);
        }
    }

    /**
     * Driving leg followed by a stop: the service may start in {@code [fromS; toS]} (seconds on the planning
     * timeline); the last leg back to the depot is {@link #toDepot}.
     */
    public record Leg(double drivingS, double fromS, double toS, double serviceS) {

        public static Leg toDepot(double drivingS) {
            return new Leg(drivingS, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, 0);
        }
    }

    public enum PauseKind { BREAK, DAILY_REST, REDUCED_REST }

    /**
     * @param leg    index of the leg whose approach contains the pause ({@code atStop}: taken at its stop, after
     *               arrival and before the service)
     */
    public record Pause(int leg, boolean atStop, double startS, double durationS, PauseKind kind) {

        public boolean rest() {
            return kind != PauseKind.BREAK;
        }
    }

    /** Arrival, service start and end of the stop after every leg. */
    public record Visit(double arrivalS, double startS, double endS) {
    }

    /**
     * @param lateLegs      legs whose service cannot start inside the window
     * @param limitExceeded a driving / duty limit of the mode is exceeded
     */
    public record Plan(CrewMode mode, double departureS, List<Visit> visits, List<Pause> pauses, double drivingS,
                       double endS, double restS, double overtimeS, int extendedDays, int reducedRests,
                       Set<Integer> lateLegs, boolean limitExceeded) {

        public boolean ok() {
            return lateLegs.isEmpty() && !limitExceeded;
        }

        /** Departure → back at the depot, including rests. */
        public double elapsedS() {
            return endS - departureS;
        }

        /** Paid duty time: elapsed minus daily rests. */
        public double workS() {
            return elapsedS() - restS;
        }

        public double breakS() {
            return pauses.stream().filter(p -> !p.rest()).mapToDouble(Pause::durationS).sum();
        }

        public List<Pause> rests() {
            return pauses.stream().filter(Pause::rest).toList();
        }

        /** Cost on top of {@code fixed + km + paid hours + overtime}: allowances or the second driver. */
        public BigDecimal extraCost(Costs costs) {
            BigDecimal extra = switch (mode) {
                case SOLO -> BigDecimal.ZERO;
                case OVERNIGHT_REST -> costs.rates().overnightAllowance().multiply(BigDecimal.valueOf(rests().size()));
                case DOUBLE_CREW -> costs.rates().secondDriverPerHour()
                        .multiply(paidHours(elapsedS(), overtimeS, costs.rates()));
            };
            return extra.setScale(2, RoundingMode.HALF_UP);
        }

        /** Time-dependent cost used to compare the modes (fixed and km costs are the same for all of them). */
        public BigDecimal timeCost(Costs costs) {
            return costs.ratePerHour().multiply(paidHours(workS(), overtimeS, costs.rates())).add(extraCost(costs))
                    .setScale(2, RoundingMode.HALF_UP);
        }

        private static BigDecimal paidHours(double workS, double overtimeS, Rates rates) {
            return BigDecimal.valueOf(workS / 3600)
                    .add(rates.overtimeFactor().subtract(BigDecimal.ONE).multiply(BigDecimal.valueOf(overtimeS / 3600)));
        }
    }

    /** Solo if it fits the daily limits, otherwise {@link #remedy}. */
    public static Optional<Plan> choose(double departureS, List<Leg> legs, Rules rules, Costs costs) {
        Plan solo = solo(departureS, legs, rules);
        return solo.ok() ? Optional.of(solo) : remedy(departureS, legs, rules, costs);
    }

    /** One driver, one day, strict 9 h driving / 13 h shift (same timing as {@code HoursOfServiceCheck.check}). */
    public static Plan solo(double departureS, List<Leg> legs, Rules rules) {
        return simulate(departureS, legs, rules, CrewMode.SOLO, false, false);
    }

    /**
     * Cheapest feasible remedy for a chain that does not fit the strict solo day: extended solo day, overnight
     * rest(s) (regular first, reduced only when needed) or double crew. Empty when none is feasible.
     */
    public static Optional<Plan> remedy(double departureS, List<Leg> legs, Rules rules, Costs costs) {
        List<Plan> candidates = List.of(
                simulate(departureS, legs, rules, CrewMode.OVERNIGHT_REST, false, false),
                simulate(departureS, legs, rules, CrewMode.OVERNIGHT_REST, true, false),
                simulate(departureS, legs, rules, CrewMode.OVERNIGHT_REST, true, true),
                simulate(departureS, legs, rules, CrewMode.DOUBLE_CREW, false, false));
        // List order is the tie-break: stable min keeps the first of equal cost.
        return candidates.stream().filter(Plan::ok)
                .min(Comparator.comparing((Plan p) -> p.timeCost(costs))
                        .thenComparingInt(p -> p.extendedDays() + p.reducedRests()));
    }

    static Plan simulate(double departureS, List<Leg> legs, Rules rules, CrewMode mode, boolean allowExtension,
                         boolean allowReduced) {
        boolean multi = mode == CrewMode.DOUBLE_CREW;
        boolean rests = mode == CrewMode.OVERNIGHT_REST;
        Day day = new Day(departureS);
        double t = departureS;
        double driving = 0;
        int extended = 0;
        int reduced = 0;
        double restS = 0;
        double overtime = 0;
        List<Pause> pauses = new ArrayList<>();
        List<Visit> visits = new ArrayList<>();
        Set<Integer> late = new LinkedHashSet<>();
        for (int i = 0; i < legs.size(); i++) {
            Leg leg = legs.get(i);
            double remaining = leg.drivingS();
            while (remaining > EPS) {
                if (multi) {
                    // Breaks are taken on board while the co-driver drives (Art. 7 EU 561/2006).
                    t += remaining;
                    driving += remaining;
                    remaining = 0;
                    break;
                }
                double dayLimit = !rests ? Double.MAX_VALUE
                        : allowExtension && (day.extended || extended < rules.maxExtendedDays())
                        ? rules.extendedDrivingS() : rules.dailyDrivingS();
                double spreadLeft = rests ? rules.dailySpreadS() - (t - day.startS) : Double.MAX_VALUE;
                double chunk = Math.min(Math.min(remaining, rules.breakAfterDrivingS() - day.sinceBreakS),
                        Math.min(dayLimit - day.drivingS, spreadLeft));
                if (chunk > EPS) {
                    t += chunk;
                    remaining -= chunk;
                    driving += chunk;
                    day.drivingS += chunk;
                    day.sinceBreakS += chunk;
                    if (day.drivingS > rules.dailyDrivingS() + EPS && !day.extended) {
                        day.extended = true;
                        extended++;
                    }
                    continue;
                }
                if (!rests || (dayLimit - day.drivingS > EPS && spreadLeft > rules.breakS() + EPS)) {
                    pauses.add(new Pause(i, false, t, rules.breakS(), PauseKind.BREAK));
                    t += rules.breakS();
                    day.sinceBreakS = 0;
                    continue;
                }
                boolean reduce = allowReduced && reduced < rules.maxReducedRests();
                overtime += Math.max(0, t - day.startS - rules.targetShiftS());
                double len = reduce ? rules.reducedRestS() : rules.regularRestS();
                pauses.add(new Pause(i, false, t, len, reduce ? PauseKind.REDUCED_REST : PauseKind.DAILY_REST));
                reduced += reduce ? 1 : 0;
                restS += len;
                t += len;
                day = new Day(t);
            }
            double arrival = t;
            double start = Math.max(t, leg.fromS());
            if (rests && start + leg.serviceS() - day.startS > rules.dailySpreadS() + EPS && t - day.startS > EPS) {
                // The service no longer fits into the duty day: rest at the stop first.
                boolean reduce = allowReduced && reduced < rules.maxReducedRests();
                overtime += Math.max(0, t - day.startS - rules.targetShiftS());
                double len = reduce ? rules.reducedRestS() : rules.regularRestS();
                pauses.add(new Pause(i, true, t, len, reduce ? PauseKind.REDUCED_REST : PauseKind.DAILY_REST));
                reduced += reduce ? 1 : 0;
                restS += len;
                t += len;
                day = new Day(t);
                start = Math.max(t, leg.fromS());
            }
            if (start > leg.toS() + EPS) {
                late.add(i);
            }
            t = start + leg.serviceS();
            visits.add(new Visit(arrival, start, t));
        }
        overtime += Math.max(0, t - day.startS - rules.targetShiftS());
        boolean limit = driving > rules.weeklyDrivingS() + EPS;
        if (multi) {
            limit |= driving > rules.crewDrivingS() + EPS || t - departureS > rules.crewSpreadS() + EPS;
        } else if (!rests) {
            limit |= driving > rules.dailyDrivingS() + EPS || t - departureS > rules.dailySpreadS() + EPS;
        }
        CrewMode actual = rests && restS == 0 ? CrewMode.SOLO : mode;
        return new Plan(actual, departureS, List.copyOf(visits), List.copyOf(pauses), driving, t, restS, overtime,
                extended, reduced, late, limit);
    }

    /** Running duty day of one driver. */
    private static final class Day {
        private final double startS;
        private double drivingS;
        private double sinceBreakS;
        private boolean extended;

        private Day(double startS) {
            this.startS = startS;
        }
    }
}
