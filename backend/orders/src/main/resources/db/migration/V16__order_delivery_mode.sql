-- WS-6 §5.13 / §6.3 "Dostawa własna": who carries a marketplace order. A cart-group quote may name the seller as the
-- carrier (logistic quote carrier.mode = SELLER); checkout copies the quote's mode into the order. Every existing
-- quote and order is carried by the platform fleet, hence the PLATFORM default.
ALTER TABLE orders.delivery_quotes ADD COLUMN IF NOT EXISTS delivery_mode VARCHAR(8) NOT NULL DEFAULT 'PLATFORM';
ALTER TABLE orders.delivery_quotes ADD COLUMN IF NOT EXISTS carrier_company_id UUID;
ALTER TABLE orders.delivery_quotes ADD CONSTRAINT ck_delivery_quotes_delivery_mode
    CHECK (delivery_mode IN ('PLATFORM', 'SELLER'));

ALTER TABLE orders.orders ADD COLUMN IF NOT EXISTS delivery_mode VARCHAR(8) NOT NULL DEFAULT 'PLATFORM';
ALTER TABLE orders.orders ADD CONSTRAINT ck_orders_delivery_mode CHECK (delivery_mode IN ('PLATFORM', 'SELLER'));
