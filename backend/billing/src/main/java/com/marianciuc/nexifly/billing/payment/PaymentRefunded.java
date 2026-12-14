package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.util.UUID;

/** Published (same transaction) when part of a payment was refunded to the buyer; {@code paymentAmount} = the whole payment. */
public record PaymentRefunded(UUID paymentId, BigDecimal refunded, BigDecimal paymentAmount) {
}
