package com.marianciuc.nexifly.orders.saga;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;

/** Drives a fresh SUBMITTED/DRAFT order to a target status through the real FSM transitions (no status setter). */
final class SagaTestOrders {

    private SagaTestOrders() {
    }

    /** New order (total 1000.00 gross, nothing paid) in {@code status}. */
    static OrderEn order(OrderStatus status, Instant now) {
        OrderEn o = OrderEn.create(UUID.randomUUID(), "ZAM/2026/11/0001",
                status == OrderStatus.DRAFT ? OrderStatus.DRAFT : OrderStatus.SUBMITTED, now.minusSeconds(3600),
                "anna", "checkout");
        o.setTotalGross(new BigDecimal("1000.00"));
        drive(o, status, now.minusSeconds(1800));
        o.setPaidGross(BigDecimal.ZERO.setScale(2));
        return o;
    }

    static void drive(OrderEn o, OrderStatus status, Instant t) {
        switch (status) {
            case DRAFT, SUBMITTED -> { }
            case CANCELLED_OUT_OF_STOCK -> o.cancelOutOfStock(t, "brak");
            case CANCELLED -> o.cancel(t, "anna", "BUYER", "BUYER", null, null);
            default -> {
                o.markReserved(UUID.randomUUID(), t);
                if (status == OrderStatus.RESERVED) break;
                o.markAwaitingPayment(t, t.plus(Duration.ofHours(48)));
                if (status == OrderStatus.AWAITING_PAYMENT) break;
                if (status == OrderStatus.PAYMENT_FAILED) {
                    o.markPaymentFailed(t, "x");
                    break;
                }
                o.markPaid(t, BigDecimal.ZERO, "test");
                if (status == OrderStatus.PAID) break;
                o.startProcessing(t);
                if (status == OrderStatus.IN_PROCESSING) break;
                o.markShipped(t, "test");
                if (status == OrderStatus.SHIPPED) break;
                o.markDelivered(t, true, true, "test");
                if (status == OrderStatus.DELIVERED) break;
                if (status == OrderStatus.DISPUTED) {
                    o.markDisputed(t, "SYSTEM", "test", "SHORTAGE");
                    break;
                }
                o.complete(t, "SYSTEM", "test");
            }
        }
    }
}
