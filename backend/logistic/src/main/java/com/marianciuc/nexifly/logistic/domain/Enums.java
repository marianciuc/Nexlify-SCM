package com.marianciuc.nexifly.logistic.domain;

/** Status vocabularies (vault 81 §3 machines `shipment`, `planningRun`, `trip`; frontend `logistics/*-types.ts`). */
public final class Enums {

    private Enums() {
    }

    public enum ShipmentStatus {
        AWAITING_READINESS, READY_FOR_PLANNING, PLANNED, PICKED_UP, DELIVERED, DELIVERY_FAILED, CANCELLED
    }

    public enum ShipmentKind { ORDER, TRANSFER }

    public enum Risk { LOW, MEDIUM, HIGH }

    public enum RunStatus {
        QUEUED, MATRIX, SOLVING, PROPOSED, APPROVED, REJECTED, FAILED;

        public boolean inProgress() {
            return this == QUEUED || this == MATRIX || this == SOLVING;
        }

        public boolean open() {
            return inProgress() || this == PROPOSED;
        }
    }

    public enum RunTrigger { SCHEDULED, MANUAL }

    public enum MatrixSource { GRAPHHOPPER, FALLBACK }

    public enum TripStatus { DRAFT, APPROVED, IN_PROGRESS, COMPLETED, CANCELLED }

    public enum StopKind { PICKUP, DELIVERY }

    public enum StopStatus { PENDING, PICKED_UP, DELIVERED, DELIVERY_FAILED, SKIPPED }

    public enum VehicleStatus { AVAILABLE, ON_ROUTE, SERVICE }

    public enum DriverStatus { ACTIVE, INVITED }

    public enum DockSlotStatus { PROPOSED, CONFIRMED, IN_LOADING, LOADED, SHORT_LOADED, CANCELLED }

    public enum DocumentKind { CMR, LOAD_PLAN, WZ, PACKING_LIST, POD }

    public enum DocumentStatus { ISSUED, SIGNED, DONE, APPROVED, DELIVERED }

    public enum HuKind { EUR, IND, PARCELS }

    /**
     * Crew / rest plan of a trip under EU 561/2006 ({@code hos.CrewPlanner}): one driver within the daily limits,
     * one driver with a daily rest (overnight) on the way, or two drivers (multi-manning).
     */
    public enum CrewMode { SOLO, OVERNIGHT_REST, DOUBLE_CREW }
}
