package com.marianciuc.nexifly.billing.direct;

import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.direct.DirectInvoiceMath.RateTotal;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Per-VAT-code totals of direct invoices, written once in the transaction that issues the invoice and never updated
 * (V3 {@code invoice_rate_totals}). PROFORMA, ADVANCE and DIRECT store the full delivered value per rate (a settlement
 * invoice's header holds the amounts due after the advance deductions); a correction stores its signed deltas, also for
 * codes that only gain or only lose. Invoices issued before V3 have no rows.
 */
@Component
@RequiredArgsConstructor
class InvoiceRateTotals {

    private final EntityManager em;

    /** Must run after the invoice itself was persisted (the rows reference it). */
    void store(UUID invoiceId, List<RateTotal> totals) {
        for (RateTotal t : totals) {
            InvoiceRateTotal row = new InvoiceRateTotal();
            row.setInvoiceId(invoiceId);
            row.setVatCode(t.vatCode());
            row.setNet(Amounts.scale(t.net()));
            row.setVat(Amounts.scale(t.vat()));
            row.setGross(Amounts.scale(t.gross()));
            em.persist(row);
        }
    }

    /** The stored rows in display order (23, 8, 5, 0, ZW, NP); empty for an invoice issued before V3. */
    List<RateTotal> find(UUID invoiceId) {
        List<InvoiceRateTotal> rows = em.createQuery("select r from InvoiceRateTotal r where r.invoiceId = :id",
                InvoiceRateTotal.class).setParameter("id", invoiceId).getResultList();
        return rows.stream()
                .sorted(java.util.Comparator.comparingInt(r -> DirectInvoiceMath.displayOrder(r.getVatCode())))
                .map(r -> new RateTotal(r.getVatCode(), r.getNet(), r.getVat(), r.getGross()))
                .toList();
    }
}
