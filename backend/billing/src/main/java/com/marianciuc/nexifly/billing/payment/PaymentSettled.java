package com.marianciuc.nexifly.billing.payment;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Published (Spring event, same transaction) when {@link Settlement} books a payment on an invoice. Listeners in
 * {@code connect} / {@code financing} react without {@code payment} depending on them.
 *
 * @param goods            the invoice is a GOODS invoice (the money belongs to the issuing seller, minus commission)
 * @param invoiceGross     gross of the invoice, the denominator of the commission share
 * @param commissionNet    commission recorded on the invoice (null before it is known)
 */
public record PaymentSettled(UUID paymentId, Payment.Method method, UUID invoiceId, UUID orderId, String orderNumber,
                             UUID issuerCompanyId, boolean goods, BigDecimal amount, BigDecimal invoiceGross,
                             BigDecimal commissionNet, String paymentIntentId) {
}
