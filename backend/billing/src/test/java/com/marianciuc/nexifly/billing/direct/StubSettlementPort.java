package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.AdvancePaymentRequest;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceSettlementPort;

/**
 * A settlement port for tests of the direct-invoice module without settlements: records every call (in order, as
 * {@code "lockCompany:<id>"}, {@code "payableChanged:<number>"}, {@code "beforeCancelled:<number>"}, {@code "resolveAdvancePaidAt:<counterparty>"},
 * {@code "attachAdvancePayment:<number>"}) and does nothing: the advance's date is the requested one, else the new
 * payment's date; the attached payment id is the existing one, else a fresh random id.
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

    @Override
    public LocalDate resolveAdvancePaidAt(UUID companyId, UUID counterpartyId, BigDecimal amountGross,
                                          AdvancePaymentRequest request, LocalDate requestedPaidAt) {
        calls.add("resolveAdvancePaidAt:" + counterpartyId);
        return requestedPaidAt != null ? requestedPaidAt : request.date();
    }

    @Override
    public UUID attachAdvancePayment(Invoice advance, AdvancePaymentRequest request, BigDecimal orderGross) {
        calls.add("attachAdvancePayment:" + advance.getNumber());
        return request.newPayment() ? UUID.randomUUID() : request.paymentId();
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
