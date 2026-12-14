package com.marianciuc.nexifly.logistic.courier;

import java.util.Locale;

/**
 * Platform view of a courier parcel (WS-7 spec §5.3). ShipX statuses are mapped by {@link #fromProvider(String)}; a status
 * the mapping does not know leaves the current one untouched (the raw value is still stored and shown).
 */
public enum CourierStatus {
    CREATED(0), LABEL_READY(1), IN_TRANSIT(2), OUT_FOR_DELIVERY(3), READY_FOR_PICKUP(4), DELIVERED(5), RETURNED(5),
    CANCELLED(6), FAILED(6);

    private final int rank;

    CourierStatus(int rank) {
        this.rank = rank;
    }

    public boolean terminal() {
        return this == DELIVERED || this == RETURNED || this == CANCELLED || this == FAILED;
    }

    /** A provider report moves the parcel forward only; terminal states never change again. */
    public boolean canMoveTo(CourierStatus next) {
        return next != null && next != this && !terminal() && next.rank > rank;
    }

    /** ShipX status name (statuses page of the ShipX documentation) to the platform status; null = not mapped. */
    public static CourierStatus fromProvider(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        return switch (s) {
            case "created", "offers_prepared", "offer_selected" -> CREATED;
            case "confirmed" -> LABEL_READY;
            case "out_for_delivery" -> OUT_FOR_DELIVERY;
            case "ready_to_pickup", "ready_to_pickup_from_pok", "stack_in_box_machine", "avizo" -> READY_FOR_PICKUP;
            case "delivered" -> DELIVERED;
            case "returned_to_sender" -> RETURNED;
            case "canceled", "cancelled" -> CANCELLED;
            default -> inTransit(s) ? IN_TRANSIT : null;
        };
    }

    private static boolean inTransit(String s) {
        return s.startsWith("dispatched_") || s.startsWith("collected_") || s.startsWith("taken_")
                || s.startsWith("adopted_") || s.startsWith("sent_");
    }
}
