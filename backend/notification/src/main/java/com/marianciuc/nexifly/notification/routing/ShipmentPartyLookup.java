package com.marianciuc.nexifly.notification.routing;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Parties of a shipment, for events that only carry the trip/shipment ({@code TransportDocumentIssued}). Fed from
 * {@code ShipmentPlanned} (local projection {@code shipment_parties}); empty when the shipment was planned before
 * notification started reading it.
 */
public interface ShipmentPartyLookup {

    record Parties(UUID shipmentId, String shipmentNumber, UUID buyerCompanyId, UUID sellerCompanyId) {
    }

    Optional<Parties> byShipment(UUID shipmentId);

    List<Parties> byTrip(UUID tripId);

    ShipmentPartyLookup NONE = new ShipmentPartyLookup() {
        @Override
        public Optional<Parties> byShipment(UUID shipmentId) {
            return Optional.empty();
        }

        @Override
        public List<Parties> byTrip(UUID tripId) {
            return List.of();
        }
    };
}
