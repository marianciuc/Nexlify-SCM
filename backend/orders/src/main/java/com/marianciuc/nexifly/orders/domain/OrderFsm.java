package com.marianciuc.nexifly.orders.domain;

import static com.marianciuc.nexifly.orders.domain.OrderStatus.*;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.marianciuc.nexifly.commons.error.ConflictException;

/**
 * Transition table T1–T17 of vault note 08 §3. The only place that decides whether a status change is legal;
 * every change goes through {@link #check(OrderStatus, OrderStatus)} (invariant I4).
 */
public final class OrderFsm {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED.put(DRAFT, EnumSet.of(SUBMITTED, CANCELLED));                                   // T3, T16
        ALLOWED.put(SUBMITTED, EnumSet.of(RESERVED, CANCELLED_OUT_OF_STOCK, CANCELLED));        // T4, T5, T16
        ALLOWED.put(RESERVED, EnumSet.of(AWAITING_PAYMENT, CANCELLED));                         // T6, T16
        ALLOWED.put(AWAITING_PAYMENT, EnumSet.of(PAID, PAYMENT_FAILED, CANCELLED));             // T7, T8, T16
        ALLOWED.put(PAYMENT_FAILED, EnumSet.of(AWAITING_PAYMENT, CANCELLED));                   // T8b, T16
        ALLOWED.put(PAID, EnumSet.of(IN_PROCESSING, CANCELLED));                                // T9, T17
        ALLOWED.put(IN_PROCESSING, EnumSet.of(SHIPPED, CANCELLED));                             // T10, T17
        ALLOWED.put(SHIPPED, EnumSet.of(DELIVERED, DISPUTED));                                  // T11, T13a
        ALLOWED.put(DELIVERED, EnumSet.of(COMPLETED, DISPUTED));                                // T12, T13
        ALLOWED.put(DISPUTED, EnumSet.of(COMPLETED, CANCELLED));                                // T14, T15
        ALLOWED.put(CANCELLED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED.put(CANCELLED_OUT_OF_STOCK, EnumSet.noneOf(OrderStatus.class));
        ALLOWED.put(COMPLETED, EnumSet.noneOf(OrderStatus.class));
    }

    /** States the order may be created in (T1, T2). */
    public static final Set<OrderStatus> INITIAL = Collections.unmodifiableSet(EnumSet.of(DRAFT, SUBMITTED));

    private OrderFsm() {
    }

    public static boolean canTransition(OrderStatus from, OrderStatus to) {
        return from != null && to != null && ALLOWED.get(from).contains(to);
    }

    public static Set<OrderStatus> allowedFrom(OrderStatus from) {
        return Collections.unmodifiableSet(ALLOWED.get(from));
    }

    /** @throws ConflictException 409 {@code ORDER_INVALID_TRANSITION} */
    public static void check(OrderStatus from, OrderStatus to) {
        if (!canTransition(from, to)) {
            throw new ConflictException(OrderErrors.ORDER_INVALID_TRANSITION,
                    "Order cannot move from " + from + " to " + to);
        }
    }
}
