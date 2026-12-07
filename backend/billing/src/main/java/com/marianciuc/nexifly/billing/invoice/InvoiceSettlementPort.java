package com.marianciuc.nexifly.billing.invoice;

import java.util.UUID;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the direct-invoice module asks of settlements (WS-4 spec §5.8, §5.12), implemented by the settlement module so
 * that {@code direct} never imports it. Every method runs in the caller's transaction.
 *
 * <p>Lock order everywhere: {@link #lockCompany} first, then the invoice's {@code OrderLock}, then the rows are re-read.
 * No HTTP call may happen once {@link #lockCompany} returned: callers ask inventory (and users) before it.
 */
public interface InvoiceSettlementPort {

    /** The company's money lock (one transaction-scoped advisory lock per company); always the first lock taken. */
    @Transactional(propagation = Propagation.MANDATORY)
    void lockCompany(UUID companyId);

    /**
     * Called after every change of {@code original.credited} (a correction issued or cancelled), with the change still
     * pending in the persistence context. Keeps {@code settled} inside {@code [min(0, payable), max(0, payable)]} by
     * releasing the newest allocations first (LIFO), the last one touched re-created on its remainder.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    void payableChanged(Invoice original);

    /** Called before a direct invoice changes to CANCELLED: releases every live allocation on it. */
    @Transactional(propagation = Propagation.MANDATORY)
    void beforeCancelled(Invoice invoice);
}
