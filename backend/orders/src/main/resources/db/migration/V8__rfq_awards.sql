-- Orders created from RFQ awards (flow 43, F-02). Idempotency: one order per award (rfq_award_id).
ALTER TABLE orders.orders
    ADD COLUMN rfq_id     UUID,
    ADD COLUMN rfq_number VARCHAR(32);
CREATE UNIQUE INDEX ux_orders_rfq_award ON orders.orders (rfq_award_id) WHERE rfq_award_id IS NOT NULL;
