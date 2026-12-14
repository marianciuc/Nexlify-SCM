package com.marianciuc.nexifly.logistic.planning;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.graphhopper.jsprit.core.algorithm.VehicleRoutingAlgorithm;
import com.graphhopper.jsprit.core.algorithm.box.Jsprit;
import com.graphhopper.jsprit.core.algorithm.listener.IterationEndsListener;
import com.graphhopper.jsprit.core.algorithm.listener.VehicleRoutingAlgorithmListener;
import com.graphhopper.jsprit.core.algorithm.listener.VehicleRoutingAlgorithmListeners;
import com.graphhopper.jsprit.core.algorithm.termination.TimeTermination;
import com.graphhopper.jsprit.core.problem.Location;
import com.graphhopper.jsprit.core.problem.VehicleRoutingProblem;
import com.graphhopper.jsprit.core.problem.cost.AbstractForwardVehicleRoutingTransportCosts;
import com.graphhopper.jsprit.core.problem.driver.Driver;
import com.graphhopper.jsprit.core.problem.job.Job;
import com.graphhopper.jsprit.core.problem.job.Shipment;
import com.graphhopper.jsprit.core.problem.solution.VehicleRoutingProblemSolution;
import com.graphhopper.jsprit.core.problem.solution.route.VehicleRoute;
import com.graphhopper.jsprit.core.problem.solution.route.activity.DeliverShipment;
import com.graphhopper.jsprit.core.problem.solution.route.activity.PickupShipment;
import com.graphhopper.jsprit.core.problem.solution.route.activity.TimeWindow;
import com.graphhopper.jsprit.core.problem.solution.route.activity.TourActivity;
import com.graphhopper.jsprit.core.problem.vehicle.Vehicle;
import com.graphhopper.jsprit.core.problem.vehicle.VehicleImpl;
import com.graphhopper.jsprit.core.problem.vehicle.VehicleType;
import com.graphhopper.jsprit.core.problem.vehicle.VehicleTypeImpl;
import com.graphhopper.jsprit.core.util.Solutions;
import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Pickup-and-delivery VRP with time windows and 3 capacity dimensions on jsprit 2.0 (vault 21 §5, WP-11):
 * heterogeneous finite fleet, travel time/distance from the matrix of the vehicle's routing profile, objective
 * Σ(fixed + distance + time) with jsprit's penalty for unassigned jobs; ≤ {@code maxIterations} or the time limit.
 * Simplification: the EU 561/2006 driving limit is approximated by the shift end ({@code latestArrival}).
 *
 * <p>jsprit 2.0 {@link TimeTermination} measures from {@code startTime}, which it sets only in
 * {@code informAlgorithmStarts}: it must be registered as an algorithm listener as well as a termination criterion,
 * otherwise {@code startTime = 0}, "now − 0 &gt; limit" holds at once and the search stops after iteration 1 (the plan
 * is just the initial regret insertion). It is registered with {@code Priority.HIGH} so the clock starts before
 * jsprit's own (LOW) listener builds the initial solution: the limit bounds the whole search.
 */
@Component
public class VrpSolver {

    private static final Logger log = LoggerFactory.getLogger(VrpSolver.class);

    public VrpModel.Solution solve(VrpModel.Problem problem) {
        return solve(problem, new VehicleRoutingAlgorithmListener[0]);
    }

    /** Test seam: extra jsprit listeners (e.g. an iteration counter). */
    VrpModel.Solution solve(VrpModel.Problem problem, VehicleRoutingAlgorithmListener... extraListeners) {
        long started = System.currentTimeMillis();
        Map<String, VrpModel.Vehicle> vehicleById = new HashMap<>();
        VehicleRoutingProblem.Builder builder = VehicleRoutingProblem.Builder.newInstance()
                .setFleetSize(VehicleRoutingProblem.FleetSize.FINITE);

        for (VrpModel.Vehicle v : problem.vehicles()) {
            VehicleType type = VehicleTypeImpl.Builder.newInstance("type-" + v.id())
                    .addCapacityDimension(0, v.capacity()[0])
                    .addCapacityDimension(1, v.capacity()[1])
                    .addCapacityDimension(2, v.capacity()[2])
                    .setFixedCost(v.fixedCost())
                    .setCostPerDistance(v.perKm() / 1000.0)
                    .setCostPerTransportTime(v.perHour() / 3600.0)
                    .setCostPerServiceTime(v.perHour() / 3600.0)
                    .setProfile(v.profile())
                    .build();
            builder.addVehicle(VehicleImpl.Builder.newInstance(v.id())
                    .setType(type)
                    .setStartLocation(location(v.depotLocation()))
                    .setEndLocation(location(v.depotLocation()))
                    .setEarliestStart(v.earliestStartS())
                    .setLatestArrival(v.latestArrivalS())
                    .setReturnToDepot(true)
                    .build());
            vehicleById.put(v.id(), v);
        }
        for (VrpModel.Job j : problem.jobs()) {
            builder.addJob(Shipment.Builder.newInstance(j.id())
                    .addSizeDimension(0, j.size()[0])
                    .addSizeDimension(1, j.size()[1])
                    .addSizeDimension(2, j.size()[2])
                    .setPickupLocation(location(j.pickupLocation()))
                    .setDeliveryLocation(location(j.deliveryLocation()))
                    .setPickupTimeWindow(TimeWindow.newInstance(j.pickupFromS(), j.pickupToS()))
                    .setDeliveryTimeWindow(TimeWindow.newInstance(j.deliveryFromS(), j.deliveryToS()))
                    .setPickupServiceTime(j.pickupServiceS())
                    .setDeliveryServiceTime(j.deliveryServiceS())
                    .setPriority(Math.max(1, Math.min(10, j.priority())))
                    .build());
        }
        builder.setRoutingCost(new ProfileMatrixCosts(problem.matrices(), vehicleById));
        VehicleRoutingProblem vrp = builder.build();

        VehicleRoutingAlgorithm algorithm = Jsprit.Builder.newInstance(vrp)
                .setProperty(Jsprit.Parameter.THREADS, "2")
                .buildAlgorithm();
        algorithm.setMaxIterations(problem.maxIterations());
        TimeTermination timeLimit = new TimeTermination(problem.timeLimitMs());
        algorithm.getAlgorithmListeners().addListener(timeLimit, VehicleRoutingAlgorithmListeners.Priority.HIGH);
        algorithm.addTerminationCriterion(timeLimit);
        int[] iterations = {0};
        algorithm.addListener((IterationEndsListener) (i, vrpProblem, sols) -> iterations[0] = i);
        for (VehicleRoutingAlgorithmListener listener : extraListeners) {
            algorithm.addListener(listener);
        }
        Collection<VehicleRoutingProblemSolution> solutions = algorithm.searchSolutions();
        VehicleRoutingProblemSolution best = Solutions.bestOf(solutions);

        List<VrpModel.Route> routes = new ArrayList<>();
        for (VehicleRoute route : best.getRoutes()) {
            if (route.isEmpty()) {
                continue;
            }
            List<VrpModel.Activity> activities = new ArrayList<>();
            for (TourActivity act : route.getActivities()) {
                String jobId = ((TourActivity.JobActivity) act).getJob().getId();
                VrpModel.ActivityKind kind = act instanceof PickupShipment ? VrpModel.ActivityKind.PICKUP
                        : act instanceof DeliverShipment ? VrpModel.ActivityKind.DELIVERY : null;
                if (kind == null) {
                    continue;
                }
                activities.add(new VrpModel.Activity(jobId, kind, act.getLocation().getIndex(), act.getArrTime(),
                        act.getEndTime()));
            }
            routes.add(new VrpModel.Route(route.getVehicle().getId(), route.getStart().getEndTime(),
                    route.getEnd().getArrTime(), activities));
        }
        List<String> unassigned = best.getUnassignedJobs().stream().map(Job::getId).toList();
        long elapsed = System.currentTimeMillis() - started;
        log.debug("vrp solved: jobs={} vehicles={} iterations={}/{} limitMs={} elapsedMs={} cost={}",
                problem.jobs().size(), problem.vehicles().size(), iterations[0], problem.maxIterations(),
                problem.timeLimitMs(), elapsed, best.getCost());
        return new VrpModel.Solution(routes, unassigned, best.getCost(), elapsed);
    }

    private static Location location(int index) {
        return Location.Builder.newInstance().setIndex(index).setId("L" + index).build();
    }

    /** Transport costs read from the matrix of the vehicle's routing profile. */
    static final class ProfileMatrixCosts extends AbstractForwardVehicleRoutingTransportCosts {

        private final Map<String, DistanceMatrix> matrices;
        private final Map<String, VrpModel.Vehicle> vehicles;
        private final DistanceMatrix any;

        ProfileMatrixCosts(Map<String, DistanceMatrix> matrices, Map<String, VrpModel.Vehicle> vehicles) {
            this.matrices = matrices;
            this.vehicles = vehicles;
            this.any = matrices.values().iterator().next();
        }

        private DistanceMatrix matrixOf(Vehicle vehicle) {
            if (vehicle == null) {
                return any;
            }
            VrpModel.Vehicle v = vehicles.get(vehicle.getId());
            return v == null ? any : matrices.getOrDefault(v.profile(), any);
        }

        @Override
        public double getDistance(Location from, Location to, double departureTime, Vehicle vehicle) {
            return matrixOf(vehicle).distanceM()[from.getIndex()][to.getIndex()];
        }

        @Override
        public double getTransportTime(Location from, Location to, double departureTime, Driver driver,
                                       Vehicle vehicle) {
            return matrixOf(vehicle).durationS()[from.getIndex()][to.getIndex()];
        }

        @Override
        public double getTransportCost(Location from, Location to, double departureTime, Driver driver,
                                       Vehicle vehicle) {
            double distance = getDistance(from, to, departureTime, vehicle);
            double time = getTransportTime(from, to, departureTime, driver, vehicle);
            if (vehicle == null) {
                return distance;
            }
            var params = vehicle.getType().getVehicleCostParams();
            return distance * params.perDistanceUnit + time * params.perTransportTimeUnit;
        }
    }
}
