-- Note 24 §5.3: import entities PRICE (price list update of existing offers) and LOCATION (company delivery /
-- pickup locations) next to OFFERS, RECEIPTS, ORDERS. EDIFACT ORDERS D96A (§5.4) reuses kind ORDERS.
-- Forward-only; connections.scopes (VARCHAR(64)) already fits the longest list.
ALTER TABLE import_jobs DROP CONSTRAINT IF EXISTS ck_import_jobs_kind;
ALTER TABLE import_jobs ADD CONSTRAINT ck_import_jobs_kind
    CHECK (kind IN ('OFFERS', 'RECEIPTS', 'ORDERS', 'PRICE', 'LOCATION'));
