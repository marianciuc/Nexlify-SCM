package com.marianciuc.nexifly.billing.direct;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementPort;

/**
 * A settlement port for tests of the direct-invoice module without settlements: records every call (in order, as
 * {@code "lockCompany:<id>"}, {@code "payableChanged:<number>"}, {@code "beforeCancelled:<number>"}) and does nothing.
 */
public class StubSettlementPort implements InvoiceSettlementPort {

    private final List<String> calls = Collections.synchronizedList(new ArrayList<>());

    @Override
    public void lockCompany(UUID companyId) {
        calls.add("lockCompany:" + companyId);
    }

    @Override
    public void payableChanged(Invoice original) {
        calls.add("payableChanged:" + original.getNumber());
    }

    @Override
    public void beforeCancelled(Invoice invoice) {
        calls.add("beforeCancelled:" + invoice.getNumber());
    }

    /** The calls so far, oldest first. */
    public List<String> calls() {
        synchronized (calls) {
            return List.copyOf(calls);
        }
    }

    public void clear() {
        calls.clear();
    }
}
