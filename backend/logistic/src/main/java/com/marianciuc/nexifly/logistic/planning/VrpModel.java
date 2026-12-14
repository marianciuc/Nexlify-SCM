package com.marianciuc.nexifly.logistic.planning;

import java.util.List;
import java.util.Map;

import com.marianciuc.nexifly.logistic.routing.DistanceMatrix;

/** Solver input/output independent of jsprit (times are seconds after local midnight of the delivery date). */
public final class VrpModel {

    private VrpModel() {
    }

    /**
     * @param capacity {weightKg, floorUnits (pallets × 10), volumeDm3}
     * @param perKm    PLN / km, {@code perHour} PLN / h
     */
    public record Vehicle(String id, String profile, int depotLocation, int[] capacity, double fixedCost,
                          double perKm, double perHour, double earliestStartS, double latestArrivalS) {
    }

    /** Pickup-and-delivery job (jsprit {@code Shipment}). */
    public record Job(String id, int pickupLocation, int deliveryLocation, int[] size, double pickupFromS,
                      double pickupToS, double deliveryFromS, double deliveryToS, double pickupServiceS,
                      double deliveryServiceS, int priority) {
    }

    /** One matrix per routing profile, all indexed by the same location list. */
    public record Problem(List<Vehicle> vehicles, List<Job> jobs, Map<String, DistanceMatrix> matrices,
                          long timeLimitMs, int maxIterations) {
    }

    public enum ActivityKind { PICKUP, DELIVERY }

    public record Activity(String jobId, ActivityKind kind, int location, double arrivalS, double endS) {
    }

    /** @param departureS leaves the depot; {@code returnS} back at the depot */
    public record Route(String vehicleId, double departureS, double returnS, List<Activity> activities) {
    }

    public record Solution(List<Route> routes, List<String> unassignedJobIds, double cost, long solveMillis) {
    }
}
