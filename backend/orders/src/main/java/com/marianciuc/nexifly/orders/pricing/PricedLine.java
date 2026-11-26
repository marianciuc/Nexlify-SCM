package com.marianciuc.nexifly.orders.pricing;

import java.math.BigDecimal;

/** One server-priced line (note 08 I2/I3, note 35 §4). */
public record PricedLine(OfferInfo offer, int quantity, BigDecimal unitPriceNet, String priceSource,
                         BigDecimal vatRate, BigDecimal lineNet, BigDecimal lineVat, BigDecimal commissionRatePct,
                         BigDecimal commissionNet) {
}
