-- WS-4 (spec §5.9, §6.4): the sum of the live advances of a sales order, kept by InvoiceEventsListener from the
-- billing events (DirectInvoiceIssued / DirectInvoiceCancelled of kind ADVANCE, and of DIRECT_CORRECTION with faKind
-- KOR_ZAL by their signed gross). No CHECK >= 0: the order of a KOR_ZAL and a cancel may leave it below zero until the
-- next event; SalesOrderService.cancel compares > 0.
ALTER TABLE sales_orders ADD COLUMN advance_gross NUMERIC(15,2) NOT NULL DEFAULT 0;
