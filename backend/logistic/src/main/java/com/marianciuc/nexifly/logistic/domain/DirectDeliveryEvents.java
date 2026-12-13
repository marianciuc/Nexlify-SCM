package com.marianciuc.nexifly.logistic.domain;

import java.util.Optional;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** Handlers of the inventory {@code DirectDelivery*} events (WS-6 §5.11); implemented by {@code direct.DirectShipments}. */
public interface DirectDeliveryEvents {

    /** {@code DirectDeliveryRequested}; empty when the company has no TRANSPORT module. */
    Optional<ShipmentEn> createDirect(JsonNode payload);

    /** {@code DirectDeliveryReady}. */
    Optional<ShipmentEn> markDirectReady(UUID salesOrderId, UUID companyId);

    /** {@code DirectDeliveryCancelled}. */
    void cancelDirect(UUID salesOrderId, String reason);

    /**
     * A cancelled trip put the DIRECT shipment back to READY_FOR_PLANNING: tells inventory ({@code ShipmentUnplanned}),
     * so that the sales order leaves PLANNED and drops the old trip.
     */
    void returnedToPool(ShipmentEn shipment, UUID removedFromTripId);
}
