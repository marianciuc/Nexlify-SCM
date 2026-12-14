package com.marianciuc.nexifly.inventory.saga;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Payloads of topic {@code inventory-commands} (docs/contracts/events/inventory-commands.md, note 06 §4.2). */
public final class SagaCommands {

    private SagaCommands() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Line(UUID offerId, UUID productId, String sku, Integer qty) {
        /** Rev. 2 sends offerId; rev. 1 productId (treated as the offer id). */
        public UUID effectiveOfferId() {
            return offerId != null ? offerId : productId;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GeoPoint(Double lat, Double lon) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PreferredAllocation(UUID warehouseId, UUID offerId, Integer qty) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReserveStock(UUID orderId, String orderNumber, UUID sellerCompanyId, UUID buyerCompanyId,
                               List<Line> lines, GeoPoint dropOff, Instant expiresAt,
                               List<PreferredAllocation> preferredAllocation) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ConfirmReservation(UUID orderId, UUID reservationId) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PickedQty(UUID offerId, Integer qty) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ConsumeStock(UUID orderId, UUID reservationId, UUID shipmentId, UUID warehouseId,
                               UUID buyerCompanyId, List<PickedQty> pickedQty) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReleaseReservation(UUID orderId, UUID reservationId, String reason) {
    }
}
