package com.marianciuc.nexifly.logistic.planning;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.logistic.TestTypes;
import com.marianciuc.nexifly.logistic.domain.Enums.CrewMode;
import com.marianciuc.nexifly.logistic.domain.Enums.MatrixSource;
import com.marianciuc.nexifly.logistic.hos.CrewPlanner;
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
    @DisplayName("Idle start (consistent savings basis, run 1188)")
    class IdleStart {

        private VrpModel.Route oneJob() {
            return new VrpModel.Route("v1", 6 * H, 0, List.of(
                    new Activity("NEAR", ActivityKind.PICKUP, 1, 0, 0),
                    new Activity("NEAR", ActivityKind.DELIVERY, 3, 0, 0)));
        }

        @Test
        @DisplayName("waiting for the first open window moves the departure instead of being paid")
        void firstWindowWaitMovesTheDeparture() {
            // Pickup window from 09:00: jsprit leaves at 06:00 and waits 2 h at the warehouse.
            VrpModel.Job late = new VrpModel.Job("NEAR", 1, 3, new int[]{100, 10, 100}, 9 * H, 16 * H, 6 * H, 16 * H,
                    15 * M, 10 * M, 2);
            Map<String, VrpModel.Job> jobs = Map.of("NEAR", late);

            HoursOfServiceCheck.Result before = HoursOfServiceCheck.check(oneJob(), MATRIX, 0, jobs, Rules.eu561());
            VrpModel.Route moved = HoursOfServiceCheck.withoutIdleStart(oneJob(), MATRIX, 0, jobs, Rules.eu561());
            HoursOfServiceCheck.Result after = HoursOfServiceCheck.check(moved, MATRIX, 0, jobs, Rules.eu561());

            assertThat(moved.departureS()).isCloseTo(8 * H, within(1.0));
            assertThat(after.route().returnS()).isCloseTo(before.route().returnS(), within(1.0));
            assertThat(after.shiftS()).isCloseTo(before.shiftS() - 2 * H, within(1.0));
            assertThat(after.ok()).isTrue();
        }

        @Test
        @DisplayName("waiting before a later window is absorbed too while every window still holds")
        void laterWaitIsAbsorbedWithinWindows() {
            // Pickup 07:00 after 1 h of driving, delivery window from 12:00: 4 h 15 min idle at the buyer.
            VrpModel.Job job = new VrpModel.Job("NEAR", 1, 3, new int[]{100, 10, 100}, 6 * H, 16 * H, 12 * H, 16 * H,
                    15 * M, 10 * M, 2);
            Map<String, VrpModel.Job> jobs = Map.of("NEAR", job);

            VrpModel.Route moved = HoursOfServiceCheck.withoutIdleStart(oneJob(), MATRIX, 0, jobs, Rules.eu561());
            HoursOfServiceCheck.Result after = HoursOfServiceCheck.check(moved, MATRIX, 0, jobs, Rules.eu561());

            assertThat(moved.departureS()).isCloseTo(6 * H + 4 * H + 15 * M, within(1.0));
            assertThat(after.ok()).isTrue();
            assertThat(after.route().activities().get(1).arrivalS()).isCloseTo(12 * H, within(1.0));
        }

        @Test
        @DisplayName("no waiting, no move; a tight pickup window caps the move")
        void noWaitAndTightWindow() {
            Map<String, VrpModel.Job> open = Map.of("NEAR", job("NEAR", 1, 3, 6, 16));
            assertThat(HoursOfServiceCheck.withoutIdleStart(oneJob(), MATRIX, 0, open, Rules.eu561()).departureS())
                    .isEqualTo(6 * H);
            // Pickup must happen by 07:30; delivery from 12:00 — only the move that keeps the pickup in time is taken.
            VrpModel.Job tight = new VrpModel.Job("NEAR", 1, 3, new int[]{100, 10, 100}, 6 * H, 7.5 * H, 12 * H, 16 * H,
                    15 * M, 10 * M, 2);
            VrpModel.Route moved = HoursOfServiceCheck.withoutIdleStart(oneJob(), MATRIX, 0, Map.of("NEAR", tight),
                    Rules.eu561());
            assertThat(moved.departureS()).isEqualTo(6 * H);
            assertThat(HoursOfServiceCheck.withoutIdleStart(new VrpModel.Route("v1", 6 * H, 0, List.of()), MATRIX, 0,
                    Map.of(), Rules.eu561()).departureS()).isEqualTo(6 * H);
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

    @Nested
    @DisplayName("EU 561 remedies instead of rejecting (owner decision)")
    class CrewRemedies {

        private static final CrewPlanner.Costs COSTS = CrewPlanner.Costs.of(new BigDecimal("70.00"), TestTypes.crewRates());

        /** depot → warehouse → buyer → depot; one job, delivery window 08:00 – {@code deliveryToH}. */
        private static VrpModel.Route oneJob() {
            return new VrpModel.Route("v1", 6 * H, 0, List.of(
                    new Activity("X", ActivityKind.PICKUP, 1, 0, 0),
                    new Activity("X", ActivityKind.DELIVERY, 2, 0, 0)));
        }

        private static HoursOfServiceCheck.CrewPlan plan(double[][] hours, double deliveryToH) {
            return HoursOfServiceCheck.plan(oneJob(), matrix(hours), 0, Map.of("X", job("X", 1, 2, 8, deliveryToH)),
                    Rules.eu561(), CrewPlanner.Rules.eu561(), COSTS);
        }

        @Test
        @DisplayName("solo feasible: the route stays a plain solo day, no crew plan, no extra cost")
        void soloFeasible() {
            Map<String, VrpModel.Job> jobs = Map.of("S1", job("S1", 1, 2, 8, 16), "NEAR", job("NEAR", 1, 3, 7, 16));

            HoursOfServiceCheck.CrewPlan p = HoursOfServiceCheck.plan(route(), MATRIX, 0, jobs, Rules.eu561(),
                    CrewPlanner.Rules.eu561(), COSTS);

            assertThat(p.ok()).isTrue();
            assertThat(p.mode()).isEqualTo(CrewMode.SOLO);
            assertThat(p.crew()).isNull();
            assertThat(p.extraCost()).isEqualByComparingTo("0");
            assertThat(p.result().breaks()).hasSize(1);
            assertThat(p.paidMinutes()).isCloseTo(p.result().shiftS() / 60, within(1e-9));
        }

        @Test
        @DisplayName("needs overnight (Szczecin → Gdańsk round trip, 11.5 h driving): 11 h rest on the way back")
        void needsOvernight() {
            // depot → warehouse 1 h, warehouse → Gdańsk 5 h, Gdańsk → depot 5.5 h
            HoursOfServiceCheck.CrewPlan p = plan(new double[][]{{0, 1, 5.5}, {1, 0, 5}, {5.5, 5, 0}}, 16);

            assertThat(HoursOfServiceCheck.check(oneJob(), matrix(new double[][]{{0, 1, 5.5}, {1, 0, 5}, {5.5, 5, 0}}),
                    0, Map.of("X", job("X", 1, 2, 8, 16)), Rules.eu561()).violations()).contains(Violation.DRIVING_LIMIT);
            assertThat(p.mode()).isEqualTo(CrewMode.OVERNIGHT_REST);
            assertThat(p.result().ok()).isTrue();
            assertThat(p.crew().rests()).singleElement().satisfies(r -> {
                assertThat(r.leg()).isEqualTo(2);                                // on the return leg
                assertThat(r.startS()).isCloseTo(16 * H + 10 * M, within(1.0));    // 9 h of driving reached
                assertThat(r.durationS()).isEqualTo(11 * H);
            });
            assertThat(p.result().route().activities().get(1).arrivalS()).isCloseTo(13 * H, within(1.0));
            assertThat(p.result().route().returnS()).isCloseTo(29 * H + 40 * M, within(1.0)); // 05:40 next day
            assertThat(p.result().drivingS()).isCloseTo(11.5 * H, within(1.0));
            assertThat(p.result().breaks()).hasSize(1);
            assertThat(p.paidMinutes()).isCloseTo((23 * 60 + 40) - 11 * 60, within(0.01));
            assertThat(p.extraCost()).isEqualByComparingTo(COSTS.rates().overnightAllowance());
        }

        @Test
        @DisplayName("editable crew rates: the planned extra cost of the route follows the carrier's rates")
        void planFollowsRates() {
            double[][] hours = {{0, 1, 5.5}, {1, 0, 5}, {5.5, 5, 0}};
            CrewPlanner.Costs custom = CrewPlanner.Costs.of(new BigDecimal("70.00"),
                    new CrewPlanner.Rates(new BigDecimal("240.00"), new BigDecimal("45.00"), new BigDecimal("1.5")));

            HoursOfServiceCheck.CrewPlan p = HoursOfServiceCheck.plan(oneJob(), matrix(hours), 0,
                    Map.of("X", job("X", 1, 2, 8, 16)), Rules.eu561(), CrewPlanner.Rules.eu561(), custom);

            assertThat(p.mode()).isEqualTo(CrewMode.OVERNIGHT_REST);
            assertThat(p.extraCost()).isEqualByComparingTo("240.00");
            assertThat(p.extraCost().subtract(plan(hours, 16).extraCost())).isEqualByComparingTo("60.00");
        }

        @Test
        @DisplayName("needs double crew: an overnight rest would miss the 22:00 delivery window")
        void needsDoubleCrew() {
            // depot → warehouse 1 h, warehouse → buyer 10 h, buyer → depot 1 h
            HoursOfServiceCheck.CrewPlan p = plan(new double[][]{{0, 1, 1}, {1, 0, 10}, {1, 10, 0}}, 22);

            assertThat(p.mode()).isEqualTo(CrewMode.DOUBLE_CREW);
            assertThat(p.result().breaks()).isEmpty();                          // taken on board
            assertThat(p.crew().rests()).isEmpty();
            assertThat(p.result().route().activities().get(1).arrivalS()).isCloseTo(17 * H + 15 * M, within(1.0));
            assertThat(p.result().route().returnS()).isCloseTo(18 * H + 25 * M, within(1.0));
            assertThat(p.result().overtimeS()).isCloseTo(2 * H + 25 * M, within(1.0));
            // second driver: 45 PLN/h × (12 h 25 min + 0.5 × 2 h 25 min)
            assertThat(p.extraCost().doubleValue()).isCloseTo(45 * (12 + 25 / 60.0 + 0.5 * (2 + 25 / 60.0)), within(0.011));
        }

        @Test
        @DisplayName("infeasible: > 20 h of driving before the delivery — the job leaves the route")
        void infeasible() {
            double[][] hours = {{0, 1, 1}, {1, 0, 21}, {1, 21, 0}};
            HoursOfServiceCheck.CrewPlan p = plan(hours, 30);
            HoursOfServiceCheck.CrewEnforced e = HoursOfServiceCheck.enforceWithCrew(oneJob(), matrix(hours), 0,
                    Map.of("X", job("X", 1, 2, 8, 30)), Rules.eu561(), CrewPlanner.Rules.eu561(), COSTS);

            assertThat(p.ok()).isFalse();
            assertThat(p.mode()).isNull();
            assertThat(p.result().violations()).contains(Violation.DRIVING_LIMIT);
            assertThat(e.plan()).isNull();
            assertThat(e.removedJobs()).containsExactly("X");
        }

        @Test
        @DisplayName("enforceWithCrew keeps the job that the solo enforce would drop (9.5 h → extended day)")
        void enforceWithCrewKeepsJobs() {
            DistanceMatrix far = matrix(new double[][]{{0, 1, 5}, {1, 0, 4}, {4.5, 4, 0}});
            Map<String, VrpModel.Job> jobs = Map.of("A", new VrpModel.Job("A", 1, 1, new int[]{1, 1, 1}, 0, 24 * H, 0,
                    24 * H, 0, 0, 2), "FAR", new VrpModel.Job("FAR", 1, 2, new int[]{1, 1, 1}, 0, 24 * H, 0, 24 * H, 0, 0, 2));
            VrpModel.Route r = new VrpModel.Route("v1", 6 * H, 0, List.of(
                    new Activity("A", ActivityKind.PICKUP, 1, 0, 0),
                    new Activity("FAR", ActivityKind.PICKUP, 1, 0, 0),
                    new Activity("A", ActivityKind.DELIVERY, 1, 0, 0),
                    new Activity("FAR", ActivityKind.DELIVERY, 2, 0, 0)));

            HoursOfServiceCheck.CrewEnforced e = HoursOfServiceCheck.enforceWithCrew(r, far, 0, jobs, Rules.eu561(),
                    CrewPlanner.Rules.eu561(), COSTS);

            assertThat(e.removedJobs()).isEmpty();
            assertThat(e.plan().mode()).isEqualTo(CrewMode.SOLO);
            assertThat(e.plan().crew().extendedDays()).isEqualTo(1);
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
