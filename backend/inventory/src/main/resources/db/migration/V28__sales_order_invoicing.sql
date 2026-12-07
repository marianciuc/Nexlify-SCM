-- WS-3: what of a sales order is invoiced. invoiced_base follows DirectInvoiceIssued / DirectInvoiceCancelled
-- (billing-events); invoice_status (V26) becomes a checked value; advance_covered marks an order an advance invoice
-- covers in full.
ALTER TABLE sales_order_lines ADD COLUMN invoiced_base INT NOT NULL DEFAULT 0;
ALTER TABLE sales_orders ADD COLUMN advance_covered BOOLEAN NOT NULL DEFAULT false;
-- V26 sized the column for NOT_INVOICED (16); PARTIALLY_INVOICED has 18 characters
ALTER TABLE sales_orders ALTER COLUMN invoice_status TYPE VARCHAR(24);
ALTER TABLE sales_orders ADD CONSTRAINT ck_sales_orders_invoice_status
    CHECK (invoice_status IN ('NOT_INVOICED', 'PARTIALLY_INVOICED', 'INVOICED'));
