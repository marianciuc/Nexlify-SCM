package com.marianciuc.nexifly.billing.invoice;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lock that serialises changes of one invoice and its corrections. Implemented by the direct-invoice module; the
 * settlement module takes it (after its company lock) without knowing that module.
 */
public interface InvoiceLockPort {

    @Transactional(propagation = Propagation.MANDATORY)
    void lockFor(Invoice inv);
}
