package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;

/**
 * Driver working time after the VRP (vault 38 §2.1 and §3, vault 21 §5 — simplification of EU 561/2006):
 * <ul>
 *   <li><b>break scheduler</b>: a 45 min break is inserted where cumulative driving since the last break reaches
 *       4.5 h (inside the leg if needed); ETAs after it shift by 45 min;</li>
 *   <li>daily driving ≤ 9 h, shift (departure → return) ≤ 13 h; above the 10 h target shift the time is overtime,
 *       paid × 1.5 of {@code cost_h};</li>
 *   <li>a stop whose arrival leaves its time window after the shift is a violation: the job leaves the route and
 *       becomes unassigned instead of silently arriving late ({@link #enforce}).</li>
 * </ul>
 * Pure functions on {@link VrpModel}; non-driving work and waiting do not count as a break (conservative).
 * <p>
 * A route that breaks the solo day is not rejected straight away ({@link #plan}, {@link #enforceWithCrew}): the
 * cheapest feasible remedy of {@link CrewPlanner} is applied — extended solo day, overnight rest or double crew —
 * and only when none fits do jobs leave the route.
 */
public final class HoursOfServiceCheck {

    /** Unassigned reason: neither solo, nor overnight rest, nor double crew fits the windows and limits. */
    public static final String REASON = "Naruszenie czasu pracy kierowcy: trasa niewykonalna także z noclegiem"
            + " i podwójną obsadą (przerwa 45 min po 4,5 h, ≤ 9/10 h jazdy, ≤ 20 h jazdy załogi w 30 h, okna dostaw)";

    private HoursOfServiceCheck() {
    }

    /** Accepted design parameters (seconds). */
    public record Rules(double breakAfterDrivingS, double breakS, double maxDrivingS, double maxShiftS,
                        double targetShiftS) {

        public static Rules eu561() {
            return new Rules(4.5 * 3600, 45 * 60, 9 * 3600, 13 * 3600, 10 * 3600);
        }

        public static Rules eu561(double targetShiftHours, double maxShiftHours) {
            return new Rules(4.5 * 3600, 45 * 60, 9 * 3600, maxShiftHours * 3600, targetShiftHours * 3600);
        }
    }

    /**
     * @param beforeActivity index of the activity whose approach leg contains the break
     *                       ({@code activities.size()} = the leg back to the depot)
     */
    public record Break(int beforeActivity, double startS, double durationS) {
    }

    public enum Violation { TIME_WINDOW, DRIVING_LIMIT, SHIFT_LIMIT }

    /**
     * @param route        the route re-timed with breaks (arrival/end of every activity, return to depot)
     * @param violatedJobs jobs whose window is missed after the breaks (empty when only a limit is exceeded)
     */
    public record Result(VrpModel.Route route, List<Break> breaks, double drivingS, double shiftS, double overtimeS,
                         Set<Violation> violations, Set<String> violatedJobs) {

        public boolean ok() {
            return violations.isEmpty();
        }

        public int breakMinutes() {
            return (int) Math.round(breaks.stream().mapToDouble(Break::durationS).sum() / 60);
        }
    }

    /** Route after {@link #enforce}: {@code result == null} when every job had to leave the route. */
    public record Enforced(Result result, List<String> removedJobs) {
    }

    /** Re-times one route with breaks and checks windows and daily limits. */
    public static Result check(VrpModel.Route route, DistanceMatrix matrix, int depot, Map<String, VrpModel.Job> jobs,
                               Rules rules) {
        double t = route.departureS();
        double sinceBreak = 0;
        double driving = 0;
        int prev = depot;
        List<Break> breaks = new ArrayList<>();
        List<VrpModel.Activity> timed = new ArrayList<>();
        Set<String> violatedJobs = new LinkedHashSet<>();
        Set<Violation> violations = new LinkedHashSet<>();
        List<VrpModel.Activity> activities = route.activities();
        for (int i = 0; i <= activities.size(); i++) {
            int loc = i < activities.size() ? activities.get(i).location() : depot;
            double leg = matrix.durationS()[prev][loc];
            // Break where cumulative driving reaches the limit and driving still remains.
            double remaining = leg;
            while (sinceBreak + remaining > rules.breakAfterDrivingS()) {
                double part = rules.breakAfterDrivingS() - sinceBreak;
                t += part;
                remaining -= part;
                breaks.add(new Break(i, t, rules.breakS()));
                t += rules.breakS();
                sinceBreak = 0;
            }
            t += remaining;
            sinceBreak += remaining;
            driving += leg;
            prev = loc;
            if (i == activities.size()) {
                break;
            }
            VrpModel.Activity a = activities.get(i);
            VrpModel.Job job = jobs.get(a.jobId());
            boolean pickup = a.kind() == VrpModel.ActivityKind.PICKUP;
            double from = job == null ? 0 : pickup ? job.pickupFromS() : job.deliveryFromS();
            double to = job == null ? Double.MAX_VALUE : pickup ? job.pickupToS() : job.deliveryToS();
            double service = job == null ? a.endS() - a.arrivalS()
                    : pickup ? job.pickupServiceS() : job.deliveryServiceS();
            double arrival = t;
            if (arrival > to + 1e-6) {
                violations.add(Violation.TIME_WINDOW);
                violatedJobs.add(a.jobId());
            }
            double start = Math.max(arrival, from);
            t = start + service;
            timed.add(new VrpModel.Activity(a.jobId(), a.kind(), a.location(), arrival, t));
        }
        double shift = t - route.departureS();
        if (driving > rules.maxDrivingS() + 1e-6) {
            violations.add(Violation.DRIVING_LIMIT);
        }
        if (shift > rules.maxShiftS() + 1e-6) {
            violations.add(Violation.SHIFT_LIMIT);
        }
        double overtime = Math.max(0, shift - rules.targetShiftS());
        VrpModel.Route retimed = new VrpModel.Route(route.vehicleId(), route.departureS(), t, timed);
        return new Result(retimed, List.copyOf(breaks), driving, shift, overtime, violations, violatedJobs);
    }

    /**
     * The route with the latest departure that changes no outcome: jsprit starts every vehicle at the shift start, so
     * a stop whose window is not open yet makes the driver wait — paid as shift time although nobody would leave the
     * depot that early. Departure moves later by the cumulative waiting up to the last waiting stop that still keeps
     * every window (no new violation) and the return time; the first waiting stop alone always qualifies. Driving
     * breaks depend on driving time only, so they are unchanged. A solo trip is priced without such idle time
     * ({@code SoloCostEstimator}), so the plan must not pay it either (consistent basis of the savings).
     */
    public static VrpModel.Route withoutIdleStart(VrpModel.Route route, DistanceMatrix matrix, int depot,
                                                  Map<String, VrpModel.Job> jobs, Rules rules) {
        if (route.activities().isEmpty()) {
            return route;
        }
        Result base = check(route, matrix, depot, jobs, rules);
        List<Double> shifts = new ArrayList<>();
        double cumulative = 0;
        for (VrpModel.Activity a : base.route().activities()) {
            VrpModel.Job job = jobs.get(a.jobId());
            double service = job == null ? a.endS() - a.arrivalS()
                    : a.kind() == VrpModel.ActivityKind.PICKUP ? job.pickupServiceS() : job.deliveryServiceS();
            double wait = a.endS() - service - a.arrivalS();
            if (wait > 1) {
                cumulative += wait;
                shifts.add(cumulative);
            }
        }
        for (int k = shifts.size() - 1; k >= 0; k--) {
            VrpModel.Route moved = new VrpModel.Route(route.vehicleId(), route.departureS() + shifts.get(k),
                    route.returnS(), route.activities());
            Result r = check(moved, matrix, depot, jobs, rules);
            if (base.violations().containsAll(r.violations()) && r.route().returnS() <= base.route().returnS() + 1e-6) {
                return moved;
            }
        }
        return route;
    }

    /**
     * Applies {@link #check} and removes violating jobs (both activities) until the route is feasible: jobs that
     * miss their window first; if only a daily limit is exceeded, the job of the last delivery goes.
     */
    public static Enforced enforce(VrpModel.Route route, DistanceMatrix matrix, int depot,
                                   Map<String, VrpModel.Job> jobs, Rules rules) {
        List<String> removed = new ArrayList<>();
        VrpModel.Route current = route;
        while (true) {
            Result result = check(current, matrix, depot, jobs, rules);
            if (result.ok()) {
                return new Enforced(result, removed);
            }
            Set<String> drop = new LinkedHashSet<>(result.violatedJobs());
            if (drop.isEmpty()) {
                List<VrpModel.Activity> acts = current.activities();
                drop.add(acts.get(acts.size() - 1).jobId());
            }
            removed.addAll(drop);
            List<VrpModel.Activity> kept = current.activities().stream().filter(a -> !drop.contains(a.jobId())).toList();
            if (kept.isEmpty()) {
                return new Enforced(null, removed);
            }
            current = new VrpModel.Route(current.vehicleId(), current.departureS(), current.returnS(), kept);
        }
    }

    /**
     * Route with its crew decision: {@code mode == null} when neither solo nor any remedy is feasible (then
     * {@code result} is the solo check with its violations and {@code crew} is {@code null}).
     *
     * @param crew      remedy plan (rests, allowances used); {@code null} for a plain solo day
     * @param extraCost overnight allowances or second driver (PLN, 0 for solo)
     */
    public record CrewPlan(Result result, CrewMode mode, CrewPlanner.Plan crew, BigDecimal extraCost) {

        public boolean ok() {
            return mode != null;
        }

        public double paidMinutes() {
            return (crew == null ? result.shiftS() : crew.workS()) / 60;
        }
    }

    /** {@link #enforceWithCrew} outcome: {@code plan == null} when every job had to leave the route. */
    public record CrewEnforced(CrewPlan plan, List<String> removedJobs) {
    }

    /**
     * Solo when {@link #check} passes; otherwise the cheapest feasible {@link CrewPlanner#remedy} re-timed onto the
     * route (breaks, rests, ETAs, overtime per duty day).
     */
    public static CrewPlan plan(VrpModel.Route route, DistanceMatrix matrix, int depot, Map<String, VrpModel.Job> jobs,
                                Rules rules, CrewPlanner.Rules crewRules, CrewPlanner.Costs costs) {
        Result solo = check(route, matrix, depot, jobs, rules);
        if (solo.ok()) {
            return new CrewPlan(solo, CrewMode.SOLO, null, BigDecimal.ZERO.setScale(2));
        }
        List<VrpModel.Activity> activities = route.activities();
        List<CrewPlanner.Leg> legs = new ArrayList<>();
        int prev = depot;
        for (VrpModel.Activity a : activities) {
            double leg = matrix.durationS()[prev][a.location()];
            VrpModel.Job job = jobs.get(a.jobId());
            boolean pickup = a.kind() == VrpModel.ActivityKind.PICKUP;
            legs.add(job == null ? new CrewPlanner.Leg(leg, 0, Double.MAX_VALUE, a.endS() - a.arrivalS())
                    : pickup ? new CrewPlanner.Leg(leg, job.pickupFromS(), job.pickupToS(), job.pickupServiceS())
                    : new CrewPlanner.Leg(leg, job.deliveryFromS(), job.deliveryToS(), job.deliveryServiceS()));
            prev = a.location();
        }
        legs.add(CrewPlanner.Leg.toDepot(matrix.durationS()[prev][depot]));
        Optional<CrewPlanner.Plan> remedy = CrewPlanner.remedy(route.departureS(), legs, crewRules, costs);
        if (remedy.isEmpty()) {
            return new CrewPlan(solo, null, null, BigDecimal.ZERO.setScale(2));
        }
        CrewPlanner.Plan p = remedy.get();
        List<VrpModel.Activity> timed = new ArrayList<>();
        for (int i = 0; i < activities.size(); i++) {
            VrpModel.Activity a = activities.get(i);
            CrewPlanner.Visit v = p.visits().get(i);
            timed.add(new VrpModel.Activity(a.jobId(), a.kind(), a.location(), v.arrivalS(), v.endS()));
        }
        List<Break> breaks = p.pauses().stream().filter(x -> !x.rest())
                .map(x -> new Break(x.leg(), x.startS(), x.durationS())).toList();
        Result result = new Result(new VrpModel.Route(route.vehicleId(), route.departureS(), p.endS(), timed), breaks,
                p.drivingS(), p.elapsedS(), p.overtimeS(), Set.of(), Set.of());
        return new CrewPlan(result, p.mode(), p, p.extraCost(costs));
    }

    /**
     * {@link #enforce} with remedies: jobs leave the route only while neither solo nor a remedy is feasible (same
     * drop order — window violators of the solo check first, else the last delivery).
     */
    public static CrewEnforced enforceWithCrew(VrpModel.Route route, DistanceMatrix matrix, int depot,
                                               Map<String, VrpModel.Job> jobs, Rules rules,
                                               CrewPlanner.Rules crewRules, CrewPlanner.Costs costs) {
        List<String> removed = new ArrayList<>();
        VrpModel.Route current = route;
        while (true) {
            CrewPlan plan = plan(current, matrix, depot, jobs, rules, crewRules, costs);
            if (plan.ok()) {
                return new CrewEnforced(plan, removed);
            }
            Set<String> drop = new LinkedHashSet<>(plan.result().violatedJobs());
            if (drop.isEmpty()) {
                List<VrpModel.Activity> acts = current.activities();
                drop.add(acts.get(acts.size() - 1).jobId());
            }
            removed.addAll(drop);
            List<VrpModel.Activity> kept = current.activities().stream().filter(a -> !drop.contains(a.jobId())).toList();
            if (kept.isEmpty()) {
                return new CrewEnforced(null, removed);
            }
            current = new VrpModel.Route(current.vehicleId(), current.departureS(), current.returnS(), kept);
        }
    }

    /**
     * Breaks of a single out-and-back trip (checkout quote, vault 38 §2.3): driving legs separated by stops.
     *
     * @return number of 45 min breaks
     */
    public static int breaksForLegs(double[] legDrivingS, Rules rules) {
        double sinceBreak = 0;
        int count = 0;
        for (double leg : legDrivingS) {
            double remaining = leg;
            while (sinceBreak + remaining > rules.breakAfterDrivingS()) {
                remaining -= rules.breakAfterDrivingS() - sinceBreak;
                count++;
                sinceBreak = 0;
            }
            sinceBreak += remaining;
        }
        return count;
    }
}
