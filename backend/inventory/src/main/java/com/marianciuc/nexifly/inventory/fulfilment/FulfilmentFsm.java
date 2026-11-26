package com.marianciuc.nexifly.inventory.fulfilment;

import java.util.Map;
import java.util.Set;

import com.marianciuc.nexifly.commons.error.ConflictException;
import com.marianciuc.nexifly.inventory.fulfilment.FulfilmentOrder.Status;

/** Queue machine: PAID → IN_PROCESSING → READY_FOR_PLANNING; PAID / IN_PROCESSING → CANCELLED. */
public final class FulfilmentFsm {

    private static final Map<Status, Set<Status>> NEXT = Map.of(
            Status.PAID, Set.of(Status.IN_PROCESSING, Status.CANCELLED),
            Status.IN_PROCESSING, Set.of(Status.READY_FOR_PLANNING, Status.CANCELLED),
            Status.READY_FOR_PLANNING, Set.of(),
            Status.CANCELLED, Set.of());

    private FulfilmentFsm() {
    }

    public static boolean canMove(Status from, Status to) {
        return NEXT.getOrDefault(from, Set.of()).contains(to);
    }

    public static void require(Status from, Status to) {
        if (!canMove(from, to)) {
            throw new ConflictException("ORDER_INVALID_TRANSITION", "Order is " + from + ", cannot become " + to);
        }
    }
}
