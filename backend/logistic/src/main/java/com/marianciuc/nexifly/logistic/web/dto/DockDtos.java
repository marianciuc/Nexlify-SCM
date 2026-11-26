package com.marianciuc.nexifly.logistic.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Shapes of `frontend/src/api/warehouse/types.ts` (SCR-318/319 loading day) — dock slots are produced by logistic. */
public final class DockDtos {

    private DockDtos() {
    }

    public record LoadingUnit(String sscc, String label, int stop, double weightKg, boolean scanned) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ForeignScan(String sscc, String code, Integer stop) {
    }

    public record LoadingDocument(String number, String kind, String caption, String status) {
    }

    public record Window(String start, String end) {
    }

    public record RequestedWindow(String start, String end, String reason) {
    }

    public record VehicleRef(String plate, String type) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DockBooking(String id, String dockId, String start, String end, String documentNo, String status,
                              String tripNo, VehicleRef vehicle, String driverName, Integer unitCount,
                              RequestedWindow requestedWindow, String sealNo, List<LoadingUnit> units,
                              List<ForeignScan> foreignScans,
                              @JsonInclude(JsonInclude.Include.ALWAYS) List<PlanningDtos.PlanPallet> plan,
                              List<LoadingDocument> documents, String shortReason) {
    }

    public record DockRef(String id, String label) {
    }

    public record LoadingDay(String warehouseCode, String date, String planNo, String confirmBy, List<DockRef> docks,
                             List<DockBooking> bookings) {
    }

    public record ConfirmInput(List<String> ids) {
    }

    public record ChangeRequestInput(String slotId, String start, String end, String reason) {
    }

    public record ScanInput(String slotId, String code) {
    }

    public record CompleteLoadingInput(String slotId, String sealNo, String driverName, String storekeeperName,
                                       String shortReason) {
    }
}
