-- Orders imported from a buyer ERP via integration (POST /api/v1/orders/imports, note 08 §7, flow 44).
-- Idempotency: one order per (buyer, external_ref). import_flags: comma-separated review flags (PRICE_MISMATCH, REVIEW).
ALTER TABLE orders.orders
    ADD COLUMN IF NOT EXISTS external_ref VARCHAR(128),
    ADD COLUMN IF NOT EXISTS import_flags VARCHAR(128);
CREATE UNIQUE INDEX IF NOT EXISTS ux_orders_buyer_external_ref
    ON orders.orders (buyer_company_id, external_ref) WHERE external_ref IS NOT NULL;
