package com.marianciuc.nexifly.orders.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Seller offer as returned by inventory {@code GET /api/v1/catalog/offers?ids=} (ProductOffer + optional extras). */
public record OfferInfo(
        String id,
        String masterProductId,
        UUID sellerId,
        String sellerName,
        String sellerCity,
        String sellerNip,
        int sellerScore,
        String status,
        List<Tier> tiers,
        String priceSource,
        int moq,
        int step,
        String unit,
        LocalDate deliveryFrom,
        double weightKg,
        String productName,
        String gtin,
        BigDecimal vatRate,
        BigDecimal commissionRatePct,
        BigDecimal unitCostEstimate,
        String warehouseId) {

    public record Tier(int minQty, BigDecimal unitPrice) {
    }
}
