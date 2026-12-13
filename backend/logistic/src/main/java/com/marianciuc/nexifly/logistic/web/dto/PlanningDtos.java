package com.marianciuc.nexifly.logistic.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Shapes of `frontend/src/api/logistics/planning-types.ts` (field names and nullability as in TS). */
public final class PlanningDtos {

    private PlanningDtos() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PoolShipment(String id, String number, String sender, String receiver, String lane, String poolDate,
                               String date, String windowFrom, String windowTo, int hu, double weightKg, double ldm,
                               String status, String orderNumber, String kind) {
    }

    public record StopShipment(String orderNumber, String shipmentNumber) {
    }

    public record PlanningParams(@Min(5) @Max(600) int timeLimitS, @NotBlank String depot,
                                 @NotNull List<String> vehicleTypes, boolean includeBackhauls) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanStop(int seq, String kind, String company, String place, String windowFrom, String windowTo,
                           String eta, int pallets, String forDate, double lat, double lng,
                           List<StopShipment> shipments) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanPallet(int stop, Boolean wrongOrder) {
    }

    public record TripCostShare(String order, double share) {
    }

    /**
     * Vehicle base. {@code plannedKm} counts the leg from here to the first stop and the leg back from the
     * last stop; the coordinates live on the depot, not on the trip.
     */
    public record PlanDepot(String code, String name, double lat, double lng) {
    }

    public record PlanTrip(String id, int route, String vehicleType, String plate, String driver, double km,
                           int durationMin, double cost, double weightKg, double weightCapacityKg, double ldm,
                           double ldmCapacity, List<PlanStop> stops,
                           @JsonInclude(JsonInclude.Include.ALWAYS) List<PlanPallet> slots,
                           List<TripCostShare> costShares, String crewMode, int restMinutes,
                           double crewExtraCost,
                           @JsonInclude(JsonInclude.Include.NON_NULL) PlanDepot depot) {
    }

    public record UnassignedShipment(String number, String summary, String reason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanningRun(String id, int number, String date, String status, String trigger, String matrixSource,
                              String createdAt,
                              @JsonInclude(JsonInclude.Include.ALWAYS) String computedAt,
                              PlanningParams params, int shipmentsCount, List<PlanTrip> trips,
                              List<UnassignedShipment> unassigned, double soloCost, double naiveKm, double co2Kg,
                              double naiveCo2Kg, String rejectReason, String rejectComment, String error,
                              Integer progress, String requestedByEmail, String decidedByEmail) {
    }

    public record FleetVehicleOption(String plate, String type, String description, String busyTripId) {
    }

    public record DriverOption(String id, String name, String busyTripId) {
    }

    public record PlanningFleet(List<FleetVehicleOption> vehicles, List<DriverOption> drivers) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TripProofOfDelivery(String receivedBy, String at, String seal, boolean sealOk,
                                      @JsonInclude(JsonInclude.Include.ALWAYS) String shortages, int photos) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record TripStop(int seq, String kind, String company, String place, String windowFrom, String windowTo,
                           String eta, int pallets, String forDate, double lat, double lng,
                           List<StopShipment> shipments, String status,
                           @JsonInclude(JsonInclude.Include.ALWAYS) String actual,
                           TripProofOfDelivery pod, String failureReason) {
    }

    public record Position(double lat, double lng) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Trip(String id, String date, String plate, String vehicleType, String vehicleDescription,
                       @JsonInclude(JsonInclude.Include.ALWAYS) String driver, String depot, String status,
                       @JsonInclude(JsonInclude.Include.ALWAYS) String runId, double plannedKm,
                       @JsonInclude(JsonInclude.Include.ALWAYS) Double actualKm, int plannedDurationMin,
                       @JsonInclude(JsonInclude.Include.ALWAYS) Integer actualDurationMin, List<TripStop> stops,
                       Position position, String crewMode, int restMinutes, double crewExtraCost,
                       Boolean driverInactive) {
        /** A trip whose driver is in good standing (the flag is then omitted from the JSON). */
        public Trip(String id, String date, String plate, String vehicleType, String vehicleDescription, String driver,
                    String depot, String status, String runId, double plannedKm, Double actualKm, int plannedDurationMin,
                    Integer actualDurationMin, List<TripStop> stops, Position position, String crewMode, int restMinutes,
                    double crewExtraCost) {
            this(id, date, plate, vehicleType, vehicleDescription, driver, depot, status, runId, plannedKm, actualKm,
                    plannedDurationMin, actualDurationMin, stops, position, crewMode, restMinutes, crewExtraCost, null);
        }
    }

    /** 422 CONSTRAINT_VIOLATION body (DLG-404). */
    public record ConstraintViolation(int position, String company, String movedCompany, String beforeCompany,
                                      String eta, String windowFrom, String windowTo, int lateMin) {
    }

    // ---- requests

    public record StartRunRequest(@NotBlank String date) {
    }

    public record RejectRunRequest(String reason, String comment) {
    }

    public record AssignTripRequest(String runId, String driver, @NotBlank String plate) {
    }

    public record AssignTripResult(String tripId, String driver, String plate) {
    }

    public record ReorderRequest(int index, @NotBlank String direction) {
    }

    public record ApproveResult(String runId, int trips) {
    }
}
