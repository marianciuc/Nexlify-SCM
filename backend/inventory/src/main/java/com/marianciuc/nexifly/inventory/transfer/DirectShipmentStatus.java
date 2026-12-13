package com.marianciuc.nexifly.inventory.transfer;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The delivery status of a sales order carried by the company's own fleet, moved by the logistics events of its
 * {@code kind = DIRECT} shipment (WS-6 §5.11). Plain SQL on {@code sales_orders}: {@code trade} is a leaf package, nothing
 * outside it may depend on its classes. A transition applies only forward from the listed predecessors, so a replayed or
 * late event (a {@code ShipmentPlanned} after pickup or delivery) changes nothing; DELIVERED and CANCELLED are final.
 * {@code ShipmentUnplanned} (the trip was cancelled, the shipment is back in the pool) is the one step back: PLANNED → READY.
 */
@Component
class DirectShipmentStatus {

    private final NamedParameterJdbcTemplate jdbc;

    DirectShipmentStatus(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The new status of the order after the event type, or null when the event is none of the six. */
    static String statusAfter(String eventType) {
        return switch (eventType) {
            case "ShipmentPlanned" -> "PLANNED";
            case "ShipmentPickedUp" -> "IN_TRANSIT";
            case "ShipmentDelivered" -> "DELIVERED";
            case "ShipmentDeliveryFailed" -> "FAILED";
            case "ShipmentCancelled" -> "CANCELLED";
            case "ShipmentUnplanned" -> "READY";
            default -> null;
        };
    }

    /** Reasons of {@code DirectDeliveryCancelled} (SalesOrderService.withdraw), echoed by logistic. */
    private static final java.util.Set<String> OWN_WITHDRAWALS = java.util.Set.of("MODE_CHANGED", "ORDER_CANCELLED");

    /**
     * True for the {@code ShipmentCancelled} that answers a withdrawal inventory initiated itself (the seller switched to
     * pickup, or cancelled the order): the order is already CANCELLED locally, so the answer carries nothing new, and
     * applied after a re-request it would wrongly cancel the live delivery.
     */
    static boolean isOwnWithdrawal(String eventType, String reason) {
        return "ShipmentCancelled".equals(eventType) && reason != null && OWN_WITHDRAWALS.contains(reason);
    }

    private static List<String> before(String status) {
        return switch (status) {
            case "READY" -> List.of("PLANNED");
            case "PLANNED" -> List.of("REQUESTED", "READY");
            case "IN_TRANSIT" -> List.of("REQUESTED", "READY", "PLANNED");
            case "DELIVERED" -> List.of("REQUESTED", "READY", "PLANNED", "IN_TRANSIT", "FAILED");
            case "FAILED" -> List.of("PLANNED", "IN_TRANSIT");
            case "CANCELLED" -> List.of("REQUESTED", "READY", "PLANNED");
            default -> List.of();
        };
    }

    /**
     * @param carrierCompanyId the shipment's carrier = the order's company; null when the event does not say
     * @return true when the order moved
     */
    boolean apply(UUID salesOrderId, UUID carrierCompanyId, String eventType, String shipmentNumber, Instant deliveredAt) {
        String status = statusAfter(eventType);
        if (status == null) {
            return false;
        }
        return jdbc.update("""
                UPDATE sales_orders SET delivery_status = :status,
                       shipment_number = COALESCE(:shipmentNumber, shipment_number),
                       delivered_at = COALESCE(CAST(:deliveredAt AS timestamptz), delivered_at),
                       version = version + 1
                WHERE id = :id AND delivery_mode = 'OWN_FLEET' AND delivery_status IN (:before)
                  AND (CAST(:carrier AS uuid) IS NULL OR company_id = CAST(:carrier AS uuid))
                """, new MapSqlParameterSource("status", status).addValue("shipmentNumber", shipmentNumber)
                .addValue("deliveredAt", deliveredAt == null ? null : java.sql.Timestamp.from(deliveredAt))
                .addValue("id", salesOrderId).addValue("before", before(status)).addValue("carrier", carrierCompanyId)) > 0;
    }
}
