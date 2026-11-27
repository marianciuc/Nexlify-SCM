-- BL-57 (vault 39 §2.1, ADR-033): sourcing options per seller at checkout.
-- delivery_quotes keeps the ranked options shown to the buyer and the chosen allocation; orders keeps the chosen
-- allocation that is sent as ReserveStock.preferredAllocation (JSON [{warehouseId, offerId, qty}]).
ALTER TABLE orders.delivery_quotes
    ADD COLUMN IF NOT EXISTS required_by          DATE,
    ADD COLUMN IF NOT EXISTS preferred_allocation TEXT,
    ADD COLUMN IF NOT EXISTS sourcing_options     TEXT;
ALTER TABLE orders.orders
    ADD COLUMN IF NOT EXISTS preferred_allocation TEXT;
