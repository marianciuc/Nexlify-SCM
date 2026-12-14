package com.marianciuc.nexifly.logistic.web.dto;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/** Shapes of `frontend/src/api/logistics/ops-types.ts` and the extra types of `ops-queries.ts`. */
public final class OpsDtos {

    private OpsDtos() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record VehicleTypeSpec(@NotBlank String code, @NotBlank String label, @Positive int payloadKg,
                                  @Positive int pallets, @Positive double ldm, @NotBlank String profile,
                                  @PositiveOrZero double ratePerKm, @PositiveOrZero double ratePerHour,
                                  @PositiveOrZero double co2PerKm, boolean sealRequired, Boolean optional) {
    }

    public record TripRef(String id, String date) {
    }

    public record FleetVehicle(String id, String plate, String typeCode, String description, String depot,
                               String status, String serviceUntil, TripRef nextTrip) {
    }

    public record VehicleTripRow(String id, String date, String route, double km, double fill) {
    }

    public record VehicleDetail(String id, String plate, String typeCode, String description, String depot,
                                String status, String serviceUntil, TripRef nextTrip, VehicleTypeSpec type,
                                String month, int tripsMonth, int tripsWeek, double kmMonth, double fill,
                                List<VehicleTripRow> recentTrips) {
    }

    public record VehicleInput(String id, @NotBlank String plate, @NotBlank String typeCode, @NotBlank String depot) {
    }

    public record FleetDriver(String id, String name, String phone, String email, String depot, String status,
                              String nextTripId, List<String> categories) {
        public FleetDriver(String id, String name, String phone, String email, String depot, String status,
                           String nextTripId) {
            this(id, name, phone, email, depot, status, nextTripId, List.of());
        }
    }

    /** Driver card edit (WS-6 §5.7): the depot and the licence categories; the account data belongs to users. */
    public record DriverCardInput(String depot, List<String> categories) {
    }

    public record DriverInviteInput(@NotBlank String name, @NotBlank String phone, @NotBlank @Email String email,
                                    String depot) {
    }

    public record Depot(String code, String name, String address, double lat, double lng) {
    }

    public record DepotWithVehicles(String code, String name, String address, double lat, double lng, int vehicles) {
    }

    public record DepotInput(String code, @NotBlank String name, @NotBlank String address, @NotNull String coordinates) {
    }

    public record PoolHandlingUnit(String sscc, String kind, double weightKg) {
    }

    public record PoolListShipment(String id, String number, String sender, String receiver, String poolDate,
                                   String windowFrom, String windowTo, int hu, double weightKg, String status,
                                   String risk, List<PoolHandlingUnit> units, String orderNumber, String kind) {
    }

    public record ReportRun(String id, int number, String date, int trips, int shipments, double cost,
                            double savings) {
    }

    public record CostPoint(String month, double plan, double solo) {
    }

    public record EmptyPoint(String month, double current, double previous) {
    }

    public record LogisticsReport(String month, String to, Double savings, Double savingsShare, int runs, int trips,
                                  Double savedKm, Double savedKmShare, Double fill, Double fillDeltaPp, Double ldmFill,
                                  Double otif, Double otifDeltaPp, List<CostPoint> costSeries,
                                  List<EmptyPoint> emptySeries, List<ReportRun> runsList) {
    }

    public record LiveVehicle(String tripId, String plate, int route, double lat, double lng, int stop, int stops,
                              String eta, int delayMin, String lastSignalAt, double km) {
    }

    public record DockBoardSlot(String id, String dock, String start, String end, String ref, String status) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DockConfirmation(String id, String warehouse, String dock, String start, String end, String tripId,
                                   String status, Boolean infeasible,
                                   @JsonInclude(JsonInclude.Include.ALWAYS) String remindedAt) {
    }

    public record DockBoard(String date, String deadline, List<String> docks, List<DockBoardSlot> slots,
                            List<DockConfirmation> confirmations) {
    }

    public record DockReminderResult(int sent, List<String> infeasible) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PoolTransfer(String id, String number, String from, String to, int pallets, double weightKg,
                               double ldm, String dueDate, String status,
                               @JsonInclude(JsonInclude.Include.ALWAYS) String tripId, Integer stopFrom,
                               Integer stopTo, @JsonInclude(JsonInclude.Include.ALWAYS) Double price,
                               String insertedAt) {
    }

    public record NextRun(int number, String time) {
    }

    public record TransfersOverview(List<PoolTransfer> transfers, double revenue, NextRun nextRun) {
    }

    public record HhmmWindow(String from, String to) {
    }

    public record AtRiskShipment(String id, String number, String receiver, String sender, String windowFrom,
                                 String windowTo, int slackMin, String risk, String cause, String tripId,
                                 HhmmWindow proposedWindow, String replanDate, String notifiedAt) {
    }

    public record AtRiskActionInput(String id, @NotBlank String action, String message) {
    }

    public record AtRiskActionResult(String action, AtRiskShipment shipment) {
    }

    public record TransportDocument(String id, String number, String kind, String tripId, String tripDate,
                                    Integer stop, String stopName, String createdAt, String status) {
    }

    public record PlanningSettings(String runTime, String cutOff, double margin, double dShare, double forecastFill,
                                   int timeLimitS) {
    }

    /** SCR-418 crew rates (EU 561 remedies, PLN net); {@code updatedAt} null while the config defaults apply. */
    public record CrewRates(double overnightAllowance, double secondDriverPerHour, double overtimeFactor,
                            @JsonInclude(JsonInclude.Include.ALWAYS) String updatedAt) {
    }

    public record CrewRatesInput(
            @NotNull @DecimalMin("0") @DecimalMax("100000") @Digits(integer = 6, fraction = 2) BigDecimal overnightAllowance,
            @NotNull @DecimalMin("0") @DecimalMax("10000") @Digits(integer = 5, fraction = 2) BigDecimal secondDriverPerHour,
            @NotNull @DecimalMin("1") @DecimalMax("5") @Digits(integer = 1, fraction = 3) BigDecimal overtimeFactor) {
    }
}
