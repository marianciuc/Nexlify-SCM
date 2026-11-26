package com.marianciuc.nexifly.analytics.query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** One row of {@code order_facts}. */
public record OrderRow(UUID orderId, String number, UUID buyerId, UUID sellerId, String status,
                       BigDecimal goodsNet, BigDecimal deliveryPriceNet, BigDecimal soloCostNet,
                       BigDecimal allocatedCostNet, BigDecimal commissionNet, BigDecimal cogsNet,
                       Instant submittedAt, Instant paidAt, Instant deliveredAt, Instant completedAt,
                       Instant cancelledAt, String cancelReason, Boolean onTime, Boolean inFull,
                       BigDecimal leadTimeHours, boolean disputed, Boolean disputeUpheld, int pickupFailures,
                       int pickups) {

    /** Seller-fault cancellations (note 36 §3). */
    private static final Set<String> SELLER_FAULT = Set.of("OUT_OF_STOCK", "SELLER", "SELLER_CANCELLED",
            "SELLER_REJECTED", "STOCK_RESERVATION_FAILED");

    public boolean cancelled() {
        return cancelledAt != null || "CANCELLED".equals(status) || "REJECTED".equals(status);
    }

    public boolean sellerFaultCancel() {
        return cancelled() && cancelReason != null && SELLER_FAULT.contains(cancelReason);
    }

    public boolean paymentTimeout() {
        return cancelled() && "PAYMENT_TIMEOUT".equals(cancelReason);
    }

    public boolean delivered() {
        return deliveredAt != null || completedAt != null
                || Set.of("DELIVERED", "COMPLETED", "DISPUTED").contains(status);
    }

    public boolean inTransit() {
        return !delivered() && !cancelled()
                && Set.of("SHIPPED", "IN_TRANSIT", "PICKED_UP", "OUT_FOR_DELIVERY", "READY_FOR_PLANNING",
                "PLANNED", "IN_PROCESSING", "PAID", "RESERVED", "AWAITING_PAYMENT", "SUBMITTED").contains(status);
    }

    /** OTIF sample: delivered with known flags. */
    public boolean otifKnown() {
        return onTime != null && inFull != null;
    }

    public boolean otif() {
        return Boolean.TRUE.equals(onTime) && Boolean.TRUE.equals(inFull);
    }

    /** Lead time in hours: projected value, else delivered − submitted. */
    public Double leadHours() {
        if (leadTimeHours != null) {
            return leadTimeHours.doubleValue();
        }
        Instant end = deliveredAt != null ? deliveredAt : completedAt;
        if (end == null || submittedAt == null) {
            return null;
        }
        return (end.toEpochMilli() - submittedAt.toEpochMilli()) / 3_600_000.0;
    }

    public BigDecimal gmv() {
        BigDecimal goods = goodsNet == null ? BigDecimal.ZERO : goodsNet;
        return deliveryPriceNet == null ? goods : goods.add(deliveryPriceNet);
    }
}
