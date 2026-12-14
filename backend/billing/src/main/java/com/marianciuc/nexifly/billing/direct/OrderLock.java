package com.marianciuc.nexifly.billing.direct;

import java.util.UUID;

import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceLockPort;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serialises invoicing of one sales order (spec §11.4): a transaction-scoped PostgreSQL advisory lock keyed by the
 * order id, released on commit or rollback. Two users clicking at once never invoice one quantity twice.
 */
@Component
@RequiredArgsConstructor
public class OrderLock implements InvoiceLockPort {

    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(UUID salesOrderId) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('direct-invoice:' || ?, 0))",
                rs -> null, salesOrderId.toString());
    }

    /**
     * The lock that serialises changes of this invoice and its corrections: its sales order's; for an invoice without
     * one (seeded data) the original invoice's own id ({@code corrects_invoice_id} for a correction), so two
     * corrections or a correction and its cancel never race on {@code credited_amount}.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockFor(Invoice inv) {
        lockFor(inv.getId(), inv.getSalesOrderId(), inv.getCorrectsInvoiceId());
    }

    /** {@link #lockFor(Invoice)} from the invoice's ids (the KSeF job takes it before loading the invoice). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockFor(UUID invoiceId, UUID salesOrderId, UUID correctsInvoiceId) {
        if (salesOrderId != null) {
            lock(salesOrderId);
            return;
        }
        UUID original = correctsInvoiceId != null ? correctsInvoiceId : invoiceId;
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended('direct-invoice-id:' || ?, 0))",
                rs -> null, original.toString());
    }
}
