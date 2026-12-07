package com.marianciuc.nexifly.inventory.trade.sales;

import java.util.List;

/**
 * The invoicing status of a sales order (WS-3 plan decision 9): {@code INVOICED} iff an advance invoice covers the
 * order or every line is invoiced up to its target ({@code base_quantity}, or {@code issued_base} once the order is
 * CLOSED); {@code PARTIALLY_INVOICED} iff some quantity is invoiced; else {@code NOT_INVOICED}.
 */
public final class SalesOrderInvoicing {

    public static final String NOT_INVOICED = "NOT_INVOICED";
    public static final String PARTIALLY_INVOICED = "PARTIALLY_INVOICED";
    public static final String INVOICED = "INVOICED";

    private SalesOrderInvoicing() {
    }

    /** Sets {@code invoiceStatus} of the order from its lines; saving is the caller's job. */
    public static void recompute(SalesOrder order, List<SalesOrderLine> lines) {
        boolean closed = SalesOrder.CLOSED.equals(order.getStatus());
        boolean any = lines.stream().anyMatch(l -> l.getInvoicedBase() > 0);
        boolean all = !lines.isEmpty() && lines.stream()
                .allMatch(l -> l.getInvoicedBase() >= (closed ? l.getIssuedBase() : l.getBaseQuantity()));
        if (order.isAdvanceCovered() || all) {
            order.setInvoiceStatus(INVOICED);
        } else if (any) {
            order.setInvoiceStatus(PARTIALLY_INVOICED);
        } else {
            order.setInvoiceStatus(NOT_INVOICED);
        }
    }
}
