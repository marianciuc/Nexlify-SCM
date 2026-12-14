package com.marianciuc.nexifly.billing.event;

import java.util.UUID;

/**
 * Spring event, published in the transaction that books a payment on an invoice ({@code BillingEventPublisher.paymentReceived}).
 * Carries only the id: listeners ({@code connect}) load what they need. Lives in its own dependency-free package so that
 * the payment/invoice package cycle (T-ARCH-01 freeze store) gains no new edge.
 */
public record PaymentSettled(UUID paymentId) {
}
