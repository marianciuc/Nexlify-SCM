package com.marianciuc.nexifly.billing.ksef;

import com.marianciuc.nexifly.billing.invoice.Invoice;

/**
 * Whether the advances of an invoice's sales order cover its gross, as the module that keeps the advance ledger
 * (direct) computes it — {@code ksef} must not import {@code direct}. Asked by {@link KsefEvents} when an advance (or
 * a KOR_ZAL) moves into or out of {@code REJECTED}: a rejected advance does not count, and inventory learns the
 * coverage only from events.
 */
public interface KsefCoverage {

    /** The coverage after the change, the invoice's new {@code ksef_status} already set; null when not applicable. */
    Boolean coverageAfter(Invoice inv);
}
