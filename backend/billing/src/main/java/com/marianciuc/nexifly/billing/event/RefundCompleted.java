package com.marianciuc.nexifly.billing.event;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Spring event, published when a refund is completed ({@code BillingEventPublisher.refundCompleted}), same transaction;
 * {@code stripeRefundId} is null for refunds that never touched the provider.
 */
public record RefundCompleted(UUID orderId, BigDecimal amount, String stripeRefundId) {
}
