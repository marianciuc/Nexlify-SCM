package com.marianciuc.nexifly.orders.domain;

import java.util.EnumSet;
import java.util.Set;

/** 13 order states (vault note 08 §3, frontend {@code types/scm-domain.ts:OrderStatus}). */
public enum OrderStatus {
    DRAFT,
    SUBMITTED,
    RESERVED,
    CANCELLED_OUT_OF_STOCK,
    AWAITING_PAYMENT,
    PAID,
    PAYMENT_FAILED,
    IN_PROCESSING,
    SHIPPED,
    DELIVERED,
    COMPLETED,
    CANCELLED,
    DISPUTED;

    private static final Set<OrderStatus> TERMINAL = EnumSet.of(CANCELLED, CANCELLED_OUT_OF_STOCK, COMPLETED);
    private static final Set<OrderStatus> UNPAID = EnumSet.of(AWAITING_PAYMENT, PAYMENT_FAILED);

    public boolean isTerminal() {
        return TERMINAL.contains(this);
    }

    public boolean isCancelled() {
        return this == CANCELLED || this == CANCELLED_OUT_OF_STOCK;
    }

    public boolean isAwaitingPayment() {
        return UNPAID.contains(this);
    }
}
