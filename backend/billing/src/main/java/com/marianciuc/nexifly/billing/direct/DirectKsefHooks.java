package com.marianciuc.nexifly.billing.direct;

import java.math.BigDecimal;
import java.util.List;

import com.marianciuc.nexifly.billing.common.Amounts;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceRepository;
import com.marianciuc.nexifly.billing.ksef.KsefCoverage;
import com.marianciuc.nexifly.billing.ksef.KsefRetryGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What {@code ksef} needs to know about advances, answered from the advance ledger ({@code ksef} never imports
 * {@code direct}): the order's coverage after an advance's KSeF status changed, and whether a rejected advance may be
 * sent again.
 */
@Component
@RequiredArgsConstructor
public class DirectKsefHooks implements KsefCoverage, KsefRetryGuard {

    private final AdvanceLedgers ledgers;
    private final InvoiceRepository invoices;
    private final InventoryClient inventory;
    private final OrderLock orderLock;

    /** The order's current advance coverage (REJECTED advances do not count); null without an order. */
    @Override
    public Boolean coverageAfter(Invoice inv) {
        if (inv.getSalesOrderId() == null) {
            return null;
        }
        return ledgers.covered(inv.getIssuerCompanyId(), inv.getSalesOrderId());
    }

    /**
     * A rejected advance counts again once it is sent again: the order's counting advances plus this one (at its
     * amount after its corrections) may not exceed the order's gross → 422 {@code INVOICE_ADVANCE_EXCEEDS_ORDER}
     * (a replacement advance may have been issued meanwhile). Other kinds pass. Runs under the order's lock.
     */
    @Override
    public void beforeRetry(Invoice inv) {
        if (inv.getKind() != InvoiceKind.ADVANCE || inv.getSalesOrderId() == null) {
            return;
        }
        orderLock.lockFor(inv);
        BigDecimal existing = ledgers.ledger(inv.getIssuerCompanyId(), inv.getSalesOrderId()).gross();
        BigDecimal own = AdvanceLedgers.currentGross(inv, invoices.findByCorrectsInvoiceIdIn(List.of(inv.getId())))
                .values().stream().reduce(Amounts.ZERO, BigDecimal::add);
        BigDecimal orderGross = AdvanceLedgers.orderGross(inventory.fetch(inv.getIssuerCompanyId(),
                inv.getSalesOrderId()));
        if (existing.add(own).compareTo(orderGross) > 0) {
            throw DirectInvoiceErrors.advanceExceedsOrder(Amounts.str(existing), Amounts.str(own),
                    Amounts.str(orderGross));
        }
    }
}
