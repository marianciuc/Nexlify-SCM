package com.marianciuc.nexifly.billing.ksef;

import java.math.BigDecimal;
import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;

/**
 * What {@code ksef} needs from the module that keeps the advance ledger and the order lock (direct) — {@code ksef}
 * must not import {@code direct}. Asked when an advance (or a KOR_ZAL) moves into or out of {@code REJECTED}: a
 * rejected advance does not count, and inventory learns the coverage only from events.
 *
 * <p>In three steps, so that no HTTP call runs inside a transaction that writes rows: {@link #orderGross} outside any
 * transaction (it asks inventory and may fail: the outcome is then not recorded this time), then — inside the
 * recording transaction, before any row is written — {@link #lockOrder}, then {@link #coverageAfter} under that lock.
 */
public interface KsefCoverage {

    /** The order's gross as inventory keeps it; may throw (inventory down). No transaction needed. */
    BigDecimal orderGross(UUID companyId, UUID salesOrderId);

    /**
     * The lock issue, cancel, correction and retry of this invoice take first (spec §11.4): its sales order's, else
     * the original invoice's. Needs a transaction; taken before any row of the invoice or its submission is written.
     */
    void lockOrder(UUID invoiceId, UUID salesOrderId, UUID correctsInvoiceId);

    /** The order's coverage after the change (new {@code ksef_status} set), from the ledger, under the order lock. */
    boolean coverageAfter(Invoice inv, BigDecimal orderGross);
}
