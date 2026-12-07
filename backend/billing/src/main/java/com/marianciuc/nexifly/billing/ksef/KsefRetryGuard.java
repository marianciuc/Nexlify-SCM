package com.marianciuc.nexifly.billing.ksef;

import com.marianciuc.nexifly.billing.invoice.Invoice;

/**
 * A check before a rejected invoice is sent again, implemented where the rules live (direct) — {@code ksef} must not
 * import {@code direct}: a rejected advance counts again once it is retried, which must not take the order's advances
 * above its gross (a replacement advance may have been issued meanwhile).
 */
public interface KsefRetryGuard {

    /** Throws a domain error when {@code inv} may not be sent again; runs inside the retry's transaction. */
    void beforeRetry(Invoice inv);
}
