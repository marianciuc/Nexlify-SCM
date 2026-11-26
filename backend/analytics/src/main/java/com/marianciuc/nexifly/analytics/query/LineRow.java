package com.marianciuc.nexifly.analytics.query;

import java.math.BigDecimal;
import java.util.UUID;

/** One row of {@code order_line_facts}. */
public record LineRow(UUID orderId, String lineKey, String offerId, String productId, String sku, String productName,
                      String categoryKey, String categoryLabel, BigDecimal quantity, String unit,
                      BigDecimal unitPriceNet, BigDecimal lineNet, BigDecimal cogsNet) {

    /** Grouping key of a sold item: offer, else product, else SKU, else name. */
    public String itemKey() {
        if (offerId != null) {
            return offerId;
        }
        if (productId != null) {
            return productId;
        }
        return sku != null ? sku : productName;
    }
}
