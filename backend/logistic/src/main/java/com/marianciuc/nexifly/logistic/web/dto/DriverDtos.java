package com.marianciuc.nexifly.logistic.web.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;

/** Shapes of `frontend/src/api/driver/types.ts`. */
public final class DriverDtos {

    private DriverDtos() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DriverHandlingUnit(String sscc, String label, double weightKg, int forStop, boolean scanned,
                                     Boolean locked) {
    }

    public record DriverSeal(String number, int photos, String recordedAt) {
    }

    public record Contact(String name, String phone) {
    }

    public record DriverDamage(String id, String sscc, String label, String kind, int quantity, int photos) {
    }

    public record PartialPickup(String reason, String comment, List<String> missing) {
    }

    public record StopFailure(String reason, String comment, int photos) {
    }

    public record StopPod(String signerName, int photos, String signedAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DriverStop(String id, int sequence, String type, String name, String site, String address,
                             String windowFrom, String windowTo, int pallets, double weightKg, Contact contact,
                             String shipmentNumber, List<PlanningDtos.StopShipment> shipments, String status,
                             String arrivedAt, List<DriverHandlingUnit> units, List<String> foreignScans,
                             DriverSeal seal, String sealCheck, PartialPickup partial, StopFailure failure,
                             List<DriverDamage> damages, StopPod pod, double lat, double lng, String eta,
                             double legKm, int legMinutes) {
    }

    public record DriverDocument(String id, String kind, String number, String detail, String state) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DriverTrip(String id, String number, String date, String vehiclePlate, String vehicleType,
                             String plannedSeal, String depot, String startTime, double distanceKm,
                             int durationMinutes, String status, Integer startOdometer, Integer endOdometer,
                             String startedAt, String finishedAt, int odometer, List<DriverStop> stops,
                             List<DriverDocument> documents) {
    }

    /** `DriverScanResult`: `{ok: true, unit}` or `{ok: false, code, sscc, stop?}`. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DriverScanResult(boolean ok, DriverHandlingUnit unit, String code, String sscc, Integer stop) {
    }

    /**
     * One driver action (offline queue item {@code DriverQueuedAction}); {@code id} dedupes replays.
     *
     * @param tripId optional: the driver's trip of the day when absent
     */
    public record DriverEvent(@NotBlank String id, @NotBlank String type, String tripId, Map<String, Object> payload,
                              String queuedAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DriverEventResult(DriverTrip trip, DriverScanResult scan) {
    }

    public record PositionInput(double lat, double lng, Double speedKmh) {
    }
}
