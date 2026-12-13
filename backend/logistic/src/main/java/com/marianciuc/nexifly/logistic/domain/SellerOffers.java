package com.marianciuc.nexifly.logistic.domain;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * "Dostawa własna" (WS-6 §5.12): the seller's own delivery offered by the quote. Implemented by
 * {@code selfdelivery.SelfDeliveryService} and setter-injected into {@code ops.QuoteService}, so that no new edge enters
 * the frozen messaging/shipment/tariff/trip/ops package cycles.
 */
public interface SellerOffers {

    /**
     * @param priceNet    {@code base + perKm × km}, scale 2, half up
     * @param km          road km depot → pickup point → drop-off from the distance matrix
     * @param companyName name of the seller's company (from its pickup point), may be {@code null}
     * @param depotCode   depot the seller delivers from
     * @param minutes     road minutes of the same route
     * @param leadDays    working days between the order and the earliest delivery
     * @param matrixSource {@code GRAPHHOPPER} or {@code FALLBACK}
     */
    record SellerOffer(BigDecimal priceNet, BigDecimal km, String companyName, String depotCode, int minutes,
                       int leadDays, String matrixSource) {
    }

    /**
     * The checkout quote of the seller's own delivery: stores a {@code delivery_quotes} row (carrier = seller, mode
     * SELLER) and returns the quote response of {@code POST /quotes}; empty when {@link #offer} is.
     */
    Optional<Map<String, Object>> quote(UUID sellerCompanyId, UUID pickupWarehouseId, double dropLat, double dropLng);

    /** Empty unless the seller is enabled, has the TRANSPORT module and the drop-off lies within its radius. */
    Optional<SellerOffer> offer(UUID sellerCompanyId, UUID pickupWarehouseId, double dropLat, double dropLng);
}
