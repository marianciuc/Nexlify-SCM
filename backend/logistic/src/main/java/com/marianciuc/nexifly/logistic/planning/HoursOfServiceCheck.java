package com.marianciuc.nexifly.logistic.planning;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 */
public final class HoursOfServiceCheck {

    public static final String REASON = "Naruszenie czasu pracy kierowcy (przerwa 45 min po 4,5 h, ≤ 9 h jazdy, ≤ 13 h zmiany)";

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
