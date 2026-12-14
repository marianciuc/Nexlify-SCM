package com.marianciuc.nexifly.inventory.sourcing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Per-offer buyer price and delivery quote from the orders facade {@code POST /api/v1/orders/cart/offer-comparison}
 * (vault 39 §5). Never throws: orders unavailable → empty map, the ranking then uses catalog prices without delivery.
 */
public interface DeliveryComparison {

    record Line(String offerId, int qty) {
    }

    /** @param error domain code when orders cannot price the offer in this quantity; then the amounts are null */
    record Quote(String offerId, BigDecimal unitPriceNet, String priceSource, BigDecimal deliveryPriceNet,
                 boolean fallback, LocalDate earliestDeliveryDate, String error) {
    }

    /** @return offerId → quote; empty when orders is unavailable */
    Map<String, Quote> compare(String dropOffLocationId, List<Line> lines);
}
