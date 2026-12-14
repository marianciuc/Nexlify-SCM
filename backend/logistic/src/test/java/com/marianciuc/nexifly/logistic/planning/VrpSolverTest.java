package com.marianciuc.nexifly.logistic.planning;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import com.graphhopper.jsprit.core.algorithm.listener.IterationEndsListener;

import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import com.marianciuc.nexifly.logistic.routing.GeoPoint;
import com.marianciuc.nexifly.logistic.routing.HaversineMatrixProvider;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** T-OPT-05 / T-OPT-06 on a small Szczecin instance (vault 21 §8 example), haversine matrix. */
class VrpSolverTest {

    // 0 depot SZC1, 1 Police (seller A), 2 Goleniów (seller B), 3 Szczecin-Dąbie, 4 Gryfino, 5 Stargard
    private static final List<GeoPoint> POINTS = List.of(new GeoPoint(53.4129, 14.5869), new GeoPoint(53.5521, 14.5718),
            new GeoPoint(53.5640, 14.8279), new GeoPoint(53.3960, 14.6640), new GeoPoint(53.2525, 14.4883),
            new GeoPoint(53.3367, 15.0499));
    private static final double H = 3600;

    private final VrpSolver solver = new VrpSolver();

    private static VrpModel.Vehicle van(String id) {
        return new VrpModel.Vehicle(id, "car", 0, new int[]{1045, 80, 19_000}, 120, 1.10, 55, 6 * H, 16 * H);
    }

    private static VrpModel.Job job(String id, int from, int to, double windowFrom, double windowTo) {
        return new VrpModel.Job(id, from, to, new int[]{300, 10, 1300}, 6 * H, 16 * H, windowFrom, windowTo, 17 * 60,
                12 * 60, 2);
    }

    private static Map<String, DistanceMatrix> matrix() {
        return Map.of("car", new HaversineMatrixProvider().matrix("car", POINTS));
    }

    @Test
    void consolidatesThreeShipmentsIntoOneVan() {
        VrpModel.Problem problem = new VrpModel.Problem(List.of(van("v1"), van("v2"), van("v3")),
                List.of(job("S1", 1, 3, 8 * H, 16 * H), job("S2", 1, 4, 8 * H, 16 * H), job("S3", 2, 5, 8 * H, 16 * H)),
                matrix(), 5_000, 300);

        VrpModel.Solution solution = solver.solve(problem);

        assertThat(solution.unassignedJobIds()).isEmpty();
        assertThat(solution.routes()).hasSize(1);
        VrpModel.Route route = solution.routes().get(0);
        assertThat(route.activities()).hasSize(6);
        // every pickup precedes its delivery
        for (String id : List.of("S1", "S2", "S3")) {
            int pickup = indexOf(route, id, VrpModel.ActivityKind.PICKUP);
            int delivery = indexOf(route, id, VrpModel.ActivityKind.DELIVERY);
            assertThat(pickup).isLessThan(delivery);
        }
        // the solution is cheaper than three solo trips (fixed cost alone saves 2 × 120 PLN)
        assertThat(solution.cost()).isLessThan(3 * 120 + 200);
    }

    @Test
    void impossibleWindowLeavesTheShipmentUnassigned() {
        // T-OPT-06: delivery window 06:00–06:05 cannot be met after a pickup in Police.
        VrpModel.Problem problem = new VrpModel.Problem(List.of(van("v1")),
                List.of(job("S1", 1, 3, 8 * H, 16 * H), job("LATE", 1, 5, 6 * H, 6 * H + 300)), matrix(), 3_000, 200);

        VrpModel.Solution solution = solver.solve(problem);

        assertThat(solution.unassignedJobIds()).containsExactly("LATE");
        assertThat(solution.routes()).singleElement()
                .satisfies(r -> assertThat(r.activities()).allMatch(a -> a.jobId().equals("S1")));
    }

    @Test
    void capacityForcesASecondVehicle() {
        VrpModel.Vehicle small = new VrpModel.Vehicle("small", "car", 0, new int[]{400, 80, 19_000}, 120, 1.1, 55, 6 * H, 16 * H);
        VrpModel.Vehicle small2 = new VrpModel.Vehicle("small2", "car", 0, new int[]{400, 80, 19_000}, 120, 1.1, 55, 6 * H, 16 * H);
        VrpModel.Problem problem = new VrpModel.Problem(List.of(small, small2),
                List.of(job("A", 1, 3, 8 * H, 16 * H), job("B", 1, 4, 8 * H, 16 * H)), matrix(), 3_000, 200);

        VrpModel.Solution solution = solver.solve(problem);

        assertThat(solution.unassignedJobIds()).isEmpty();
        // 300 + 300 kg never travel together in a 400 kg vehicle: either two routes or A delivered before B loaded.
        for (VrpModel.Route route : solution.routes()) {
            int onBoard = 0;
            for (VrpModel.Activity a : route.activities()) {
                onBoard += a.kind() == VrpModel.ActivityKind.PICKUP ? 300 : -300;
                assertThat(onBoard).isLessThanOrEqualTo(400);
            }
        }
    }

    @Test
    void searchRunsAllIterationsWhenTheTimeLimitIsNotReached() {
        // Regression: TimeTermination not registered as a listener kept startTime = 0 → stop after iteration 1.
        AtomicInteger iterations = new AtomicInteger();
        VrpModel.Problem problem = new VrpModel.Problem(List.of(van("v1"), van("v2"), van("v3")),
                List.of(job("S1", 1, 3, 8 * H, 16 * H), job("S2", 1, 4, 8 * H, 16 * H), job("S3", 2, 5, 8 * H, 16 * H)),
                matrix(), 30_000, 150);

        solver.solve(problem, (IterationEndsListener) (i, vrp, sols) -> iterations.set(i));

        assertThat(iterations.get()).isEqualTo(150);
    }

    @Test
    void timeLimitBoundsTheSearchAndStillIteratesPastTheInitialSolution() {
        // 40 shipments around Szczecin, practically unlimited iterations: only the time limit can stop the search.
        Random random = new Random(42);
        List<GeoPoint> points = new ArrayList<>(List.of(POINTS.get(0)));
        List<VrpModel.Job> jobs = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            points.add(new GeoPoint(53.2 + random.nextDouble() * 0.5, 14.3 + random.nextDouble() * 0.9));
            points.add(new GeoPoint(53.2 + random.nextDouble() * 0.5, 14.3 + random.nextDouble() * 0.9));
            jobs.add(new VrpModel.Job("J" + i, 2 * i + 1, 2 * i + 2, new int[]{100, 2, 400}, 6 * H, 16 * H, 6 * H,
                    16 * H, 10 * 60, 10 * 60, 2));
        }
        List<VrpModel.Vehicle> vehicles = new ArrayList<>();
        for (int v = 0; v < 6; v++) {
            vehicles.add(van("v" + v));
        }
        long limitMs = 1_500;
        AtomicInteger iterations = new AtomicInteger();
        VrpModel.Problem problem = new VrpModel.Problem(vehicles, jobs,
                Map.of("car", new HaversineMatrixProvider().matrix("car", points)), limitMs, 1_000_000);

        VrpModel.Solution solution = solver.solve(problem, (IterationEndsListener) (i, vrp, sols) -> iterations.set(i));

        assertThat(iterations.get()).isGreaterThan(1).isLessThan(1_000_000);
        // the clock starts before the initial insertion; one iteration of overshoot plus result mapping is allowed
        assertThat(solution.solveMillis()).isGreaterThanOrEqualTo(limitMs).isLessThan(limitMs + 1_500);
        assertThat(solution.unassignedJobIds()).isEmpty();
    }

    private static int indexOf(VrpModel.Route route, String jobId, VrpModel.ActivityKind kind) {
        for (int i = 0; i < route.activities().size(); i++) {
            VrpModel.Activity a = route.activities().get(i);
            if (a.jobId().equals(jobId) && a.kind() == kind) {
                return i;
            }
        }
        return -1;
    }
}
