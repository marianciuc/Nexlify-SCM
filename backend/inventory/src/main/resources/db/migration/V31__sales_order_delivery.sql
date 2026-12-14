-- WS-6 (spec §5.11, §6.2): delivery of a direct sales order by the company's own fleet. PICKUP (default) = the buyer
-- collects; OWN_FLEET = a DirectDelivery* event feeds the company's transport pool in logistic. delivery_status follows
-- the order (REQUESTED on confirm, READY once fully issued) and the logistics-events of the shipment (kind DIRECT).
ALTER TABLE sales_orders
    ADD COLUMN delivery_mode        VARCHAR(16)      NOT NULL DEFAULT 'PICKUP',
    ADD COLUMN delivery_street      VARCHAR(200),
    ADD COLUMN delivery_postal_code VARCHAR(20),
    ADD COLUMN delivery_city        VARCHAR(100),
    ADD COLUMN delivery_lat         DOUBLE PRECISION,
    ADD COLUMN delivery_lng         DOUBLE PRECISION,
    ADD COLUMN delivery_date        DATE,
    ADD COLUMN delivery_window_from TIME             NOT NULL DEFAULT '08:00',
    ADD COLUMN delivery_window_to   TIME             NOT NULL DEFAULT '16:00',
    ADD COLUMN delivery_note        VARCHAR(2000),
    ADD COLUMN delivery_status      VARCHAR(16)      NOT NULL DEFAULT 'NONE',
    ADD COLUMN shipment_number      VARCHAR(64),
    ADD COLUMN delivered_at         TIMESTAMPTZ;
ALTER TABLE sales_orders ADD CONSTRAINT ck_sales_orders_delivery_mode
    CHECK (delivery_mode IN ('PICKUP', 'OWN_FLEET'));
ALTER TABLE sales_orders ADD CONSTRAINT ck_sales_orders_delivery_status
    CHECK (delivery_status IN ('NONE', 'REQUESTED', 'READY', 'PLANNED', 'IN_TRANSIT', 'DELIVERED', 'FAILED', 'CANCELLED'));
-- the "Do dostawy" list
CREATE INDEX ix_sales_orders_delivery ON sales_orders (company_id, delivery_status) WHERE delivery_mode = 'OWN_FLEET';
