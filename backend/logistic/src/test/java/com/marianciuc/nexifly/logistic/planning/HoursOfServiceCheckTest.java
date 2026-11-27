package com.marianciuc.nexifly.logistic.planning;

import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.planning.HoursOfServiceCheck.Rules;
import com.marianciuc.nexifly.logistic.planning.HoursOfServiceCheck.Violation;
import com.marianciuc.nexifly.logistic.planning.VrpModel.Activity;
import com.marianciuc.nexifly.logistic.planning.VrpModel.ActivityKind;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** T-LOGX-02 (vault 38 §10): breaks after 4.5 h of driving, daily limits, window violation → unassigned. */
class HoursOfServiceCheckTest {

    private static final double H = 3600;
    private static final double M = 60;
    // 0 depot, 1 seller warehouse, 2 far buyer, 3 near buyer — driving times in hours
    private static final double[][] HOURS = {
            {0, 1, 1, 1},
            {1, 0, 4, 0.5},
            {1, 4, 0, 3.5},
            {1, 0.5, 3.5, 0}};
    private static final DistanceMatrix MATRIX = matrix(HOURS);

    private static DistanceMatrix matrix(double[][] hours) {
        int n = hours.length;
        double[][] t = new double[n][n];
        double[][] d = new double[n][n];
        for (int i = 0; i < n; i++) {
            for (int j = 0; j < n; j++) {
                t[i][j] = hours[i][j] * H;
                d[i][j] = hours[i][j] * 70_000;
            }
        }
        return new DistanceMatrix(d, t, MatrixSource.FALLBACK);
    }

    private static VrpModel.Job job(String id, int pickup, int delivery, double deliveryFromH, double deliveryToH) {
        return new VrpModel.Job(id, pickup, delivery, new int[]{100, 10, 100}, 6 * H, 16 * H, deliveryFromH * H,
                deliveryToH * H, 15 * M, 10 * M, 2);
    }

    /** P S1, P NEAR at the warehouse, D NEAR (near buyer), D S1 (far buyer): 5 h of driving before D S1. */
    private static VrpModel.Route route() {
        return new VrpModel.Route("v1", 6 * H, 0, List.of(
                new Activity("S1", ActivityKind.PICKUP, 1, 0, 0),
                new Activity("NEAR", ActivityKind.PICKUP, 1, 0, 0),
                new Activity("NEAR", ActivityKind.DELIVERY, 3, 0, 0),
                new Activity("S1", ActivityKind.DELIVERY, 2, 0, 0)));
    }

    private static double etaOfLast(HoursOfServiceCheck.Result r) {
        List<Activity> acts = r.route().activities();
        return acts.get(acts.size() - 1).arrivalS();
    }

    @Nested
    @DisplayName("T-LOGX-02 break scheduler")
    class Breaks {

        @Test
        @DisplayName("T-LOGX-02: 5 h of driving gets one 45 min break and the ETA shifts by 45 min")
        void T_LOGX_02_fiveHoursOfDrivingGetABreak() {
            Map<String, VrpModel.Job> jobs = Map.of("S1", job("S1", 1, 2, 8, 16), "NEAR", job("NEAR", 1, 3, 7, 16));
            Rules noBreaks = new Rules(100 * H, 45 * M, 100 * H, 100 * H, 10 * H);

            HoursOfServiceCheck.Result withBreak = HoursOfServiceCheck.check(route(), MATRIX, 0, jobs, Rules.eu561());
            HoursOfServiceCheck.Result without = HoursOfServiceCheck.check(route(), MATRIX, 0, jobs, noBreaks);

            assertThat(withBreak.ok()).isTrue();
            assertThat(withBreak.breaks()).singleElement().satisfies(b -> {
                assertThat(b.beforeActivity()).isEqualTo(3);                 // inside the leg to the far buyer
                assertThat(b.startS()).isCloseTo(11 * H + 10 * M, within(1.0));  // 4.5 h of driving reached at 11:10
                assertThat(b.durationS()).isEqualTo(45 * M);
            });
            assertThat(etaOfLast(without)).isCloseTo(11 * H + 40 * M, within(1.0));
            assertThat(etaOfLast(withBreak)).isCloseTo(12 * H + 25 * M, within(1.0));
            assertThat(withBreak.breakMinutes()).isEqualTo(45);
            assertThat(withBreak.drivingS()).isCloseTo(6 * H, within(1.0));
            assertThat(withBreak.route().returnS()).isCloseTo(13 * H + 35 * M, within(1.0));
            assertThat(withBreak.overtimeS()).isZero();
        }

        @Test
        @DisplayName("T-LOGX-02: the break pushes a delivery out of its window → that shipment becomes unassigned")
        void T_LOGX_02_windowViolationAfterBreakUnassigns() {
            // S1 must arrive by 12:00 — feasible without the break (11:40), not with it (12:25).
            Map<String, VrpModel.Job> jobs = Map.of("S1", job("S1", 1, 2, 8, 12), "NEAR", job("NEAR", 1, 3, 7, 16));

            HoursOfServiceCheck.Result checked = HoursOfServiceCheck.check(route(), MATRIX, 0, jobs, Rules.eu561());
            HoursOfServiceCheck.Enforced enforced = HoursOfServiceCheck.enforce(route(), MATRIX, 0, jobs, Rules.eu561());

            assertThat(checked.violations()).containsExactly(Violation.TIME_WINDOW);
            assertThat(checked.violatedJobs()).containsExactly("S1");
            assertThat(enforced.removedJobs()).containsExactly("S1");
            assertThat(enforced.result().ok()).isTrue();
            assertThat(enforced.result().route().activities()).extracting(Activity::jobId).containsOnly("NEAR");
            assertThat(enforced.result().breaks()).isEmpty();
        }

        @Test
        @DisplayName("T-LOGX-02: no break below 4.5 h of driving (quote example: 1 h 45 min)")
        void T_LOGX_02_noBreakBelowLimit() {
            Map<String, VrpModel.Job> jobs = Map.of("NEAR", job("NEAR", 1, 3, 7, 16));
            VrpModel.Route shortRoute = new VrpModel.Route("v1", 6 * H, 0, List.of(
                    new Activity("NEAR", ActivityKind.PICKUP, 1, 0, 0),
                    new Activity("NEAR", ActivityKind.DELIVERY, 3, 0, 0)));

            HoursOfServiceCheck.Result r = HoursOfServiceCheck.check(shortRoute, MATRIX, 0, jobs, Rules.eu561());

            assertThat(r.ok()).isTrue();
            assertThat(r.breaks()).isEmpty();
        }
    }

    @Nested
    @DisplayName("T-LOGX-02 daily limits")
    class Limits {

        @Test
        @DisplayName("T-LOGX-02: > 9 h of driving violates the daily limit; the last delivery leaves the route")
        void T_LOGX_02_drivingLimit() {
            DistanceMatrix far = matrix(new double[][]{{0, 1, 5}, {1, 0, 4}, {4.5, 4, 0}});
            Map<String, VrpModel.Job> jobs = Map.of("A", new VrpModel.Job("A", 1, 1, new int[]{1, 1, 1}, 0, 24 * H, 0,
                    24 * H, 0, 0, 2), "FAR", new VrpModel.Job("FAR", 1, 2, new int[]{1, 1, 1}, 0, 24 * H, 0, 24 * H, 0, 0, 2));
            VrpModel.Route route = new VrpModel.Route("v1", 6 * H, 0, List.of(
                    new Activity("A", ActivityKind.PICKUP, 1, 0, 0),
                    new Activity("FAR", ActivityKind.PICKUP, 1, 0, 0),
                    new Activity("A", ActivityKind.DELIVERY, 1, 0, 0),
                    new Activity("FAR", ActivityKind.DELIVERY, 2, 0, 0)));

            HoursOfServiceCheck.Result r = HoursOfServiceCheck.check(route, far, 0, jobs, Rules.eu561());
            HoursOfServiceCheck.Enforced e = HoursOfServiceCheck.enforce(route, far, 0, jobs, Rules.eu561());

            assertThat(r.drivingS()).isCloseTo(9.5 * H, within(1.0));       // 1 + 4 + 4.5
            assertThat(r.violations()).contains(Violation.DRIVING_LIMIT);
            assertThat(r.breaks()).hasSize(2);
            assertThat(e.removedJobs()).containsExactly("FAR");
            assertThat(e.result().ok()).isTrue();
        }

        @Test
        @DisplayName("T-LOGX-02: shift above the 10 h target is overtime; above 13 h it is infeasible")
        void T_LOGX_02_overtimeAndShiftLimit() {
            DistanceMatrix m = matrix(new double[][]{{0, 2}, {2, 0}});
            VrpModel.Job longService = new VrpModel.Job("L", 1, 1, new int[]{1, 1, 1}, 0, 24 * H, 0, 24 * H,
                    4 * H, 3.5 * H, 2);
            VrpModel.Route route = new VrpModel.Route("v1", 6 * H, 0, List.of(
                    new Activity("L", ActivityKind.PICKUP, 1, 0, 0), new Activity("L", ActivityKind.DELIVERY, 1, 0, 0)));

            HoursOfServiceCheck.Result r = HoursOfServiceCheck.check(route, m, 0, Map.of("L", longService), Rules.eu561());

            assertThat(r.shiftS()).isCloseTo(11.5 * H, within(1.0));
            assertThat(r.overtimeS()).isCloseTo(1.5 * H, within(1.0));
            assertThat(r.ok()).isTrue();

            VrpModel.Job tooLong = new VrpModel.Job("L", 1, 1, new int[]{1, 1, 1}, 0, 24 * H, 0, 24 * H, 6 * H, 3.5 * H, 2);
            assertThat(HoursOfServiceCheck.check(route, m, 0, Map.of("L", tooLong), Rules.eu561()).violations())
                    .containsExactly(Violation.SHIFT_LIMIT);
        }
    }

    @ParameterizedTest(name = "legs {0} min → {1} break(s)")
    @CsvSource({"30;50;25, 0", "270, 0", "271, 1", "150;150, 1", "300;300, 2", "540;10, 2"})
    @DisplayName("T-LOGX-02: break count of a solo trip (quote)")
    void T_LOGX_02_breaksForLegs(String legs, int expected) {
        double[] legS = java.util.Arrays.stream(legs.split(";")).mapToDouble(v -> Double.parseDouble(v) * M).toArray();

        assertThat(HoursOfServiceCheck.breaksForLegs(legS, Rules.eu561())).isEqualTo(expected);
    }
}
