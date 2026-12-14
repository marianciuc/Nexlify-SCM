-- inventory: company products (WS-1). A product is the company's own stock-keeping card; its id equals the id of the
-- company's offer when one exists, so stock tables keyed by offer_id keep their values and are only re-pointed to
-- products. Market data (prices, tiers, MOQ) stays on offers; offers keeps a mirror of the shared columns
-- (written by ProductService.mirrorToOffer and StockLedger.refreshOfferCosts only).

-- (1) units dictionary
CREATE TABLE units (
    code   VARCHAR(16) PRIMARY KEY,
    label  VARCHAR(16) NOT NULL
);
INSERT INTO units (code, label) VALUES
    ('szt', 'szt.'), ('kg', 'kg'), ('g', 'g'), ('l', 'l'), ('ml', 'ml'), ('m', 'm'), ('m2', 'm²'),
    ('opak', 'opak.'), ('karton', 'karton'), ('paleta', 'paleta'), ('kpl', 'kpl.');

-- rows the migration had to guess (fallback unit, ...) for the owner to review
CREATE TABLE migration_notes (
    migration  VARCHAR(64) NOT NULL,
    entity_id  UUID        NOT NULL,
    note       TEXT        NOT NULL
);

-- offer unit text ('szt.', 'kg', 'opak.') -> units.code; anything unknown -> 'szt'
CREATE FUNCTION product_unit_code(unit_text TEXT) RETURNS VARCHAR AS $$
    SELECT COALESCE((SELECT u.code FROM units u
                     WHERE u.code = lower(regexp_replace(btrim(COALESCE(unit_text, '')), '\.+$', ''))), 'szt')
$$ LANGUAGE sql STABLE;

-- (2) products
CREATE TABLE products (
    id               UUID          PRIMARY KEY,
    company_id       UUID          NOT NULL,
    sku              VARCHAR(64)   NOT NULL,
    name             VARCHAR(255)  NOT NULL,
    gtin             VARCHAR(14),
    group_name       VARCHAR(128)  NOT NULL DEFAULT '',
    brand            VARCHAR(128)  NOT NULL DEFAULT '',
    category_id      VARCHAR(64)   REFERENCES categories (id),
    base_unit        VARCHAR(16)   NOT NULL DEFAULT 'szt' REFERENCES units (code),
    vat_rate         VARCHAR(4)    NOT NULL DEFAULT '23',
    batch_policy     VARCHAR(8)    NOT NULL DEFAULT 'FEFO',
    min_shelf_days   INT           NOT NULL DEFAULT 7,
    unit_cost        NUMERIC(15,4) NOT NULL DEFAULT 0,
    weight_kg        NUMERIC(12,3) NOT NULL DEFAULT 0,
    gross_weight_kg  NUMERIC(12,3) NOT NULL DEFAULT 0,
    dimensions_mm    VARCHAR(64)   NOT NULL DEFAULT '',
    status           VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version          BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_products_company_sku UNIQUE (company_id, sku),
    CONSTRAINT ck_products_vat_rate CHECK (vat_rate IN ('23', '8', '5', '0', 'ZW')),
    CONSTRAINT ck_products_batch_policy CHECK (batch_policy IN ('FEFO', 'FIFO', 'LIFO')),
    CONSTRAINT ck_products_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);
CREATE INDEX ix_products_company_gtin ON products (company_id, gtin);

-- (3) backfill: one product per offer, same id
INSERT INTO migration_notes (migration, entity_id, note)
SELECT 'V13', o.id, 'unit "' || o.unit || '" is not in the units dictionary: base unit set to szt'
FROM offers o
WHERE NOT EXISTS (SELECT 1 FROM units u
                  WHERE u.code = lower(regexp_replace(btrim(COALESCE(o.unit, '')), '\.+$', '')));

INSERT INTO products (id, company_id, sku, name, gtin, group_name, brand, category_id, base_unit, vat_rate,
                      batch_policy, min_shelf_days, unit_cost, weight_kg, gross_weight_kg, dimensions_mm, status,
                      created_at, updated_at)
SELECT o.id, o.seller_company_id, o.sku, m.name, m.gtin, '', m.brand, m.category_id, product_unit_code(o.unit), '23',
       o.batch_policy, o.min_shelf_days, o.unit_cost, o.weight_kg, o.gross_weight_kg, o.dimensions_mm,
       CASE WHEN o.status = 'ARCHIVED'
                 AND NOT EXISTS (SELECT 1 FROM batches b WHERE b.offer_id = o.id AND b.on_hand > 0)
            THEN 'ARCHIVED' ELSE 'ACTIVE' END,
       o.created_at, o.updated_at
FROM offers o
JOIN master_products m ON m.id = o.master_product_id;

-- (4) an offer is always backed by a product
ALTER TABLE offers ADD CONSTRAINT fk_offers_product FOREIGN KEY (id) REFERENCES products (id);

-- (5) stock tables point to products (same ids); the constraint names are looked up, not assumed
DO $$
DECLARE
    r RECORD;
BEGIN
    FOR r IN
        SELECT c.conname, c.conrelid::regclass AS tbl
        FROM pg_constraint c
        WHERE c.contype = 'f'
          AND c.confrelid = 'offers'::regclass
          AND c.conrelid IN ('stock_levels'::regclass, 'batches'::regclass, 'stock_document_lines'::regclass,
                             'stock_transfers'::regclass, 'rebalance_proposals'::regclass,
                             'fulfilment_lines'::regclass)
    LOOP
        EXECUTE format('ALTER TABLE %s DROP CONSTRAINT %I', r.tbl, r.conname);
        EXECUTE format('ALTER TABLE %s ADD CONSTRAINT %I FOREIGN KEY (offer_id) REFERENCES products (id)',
                       r.tbl, r.conname);
    END LOOP;
END $$;

-- (6) safety net: an offer inserted without a product (legacy writers, seeds loaded after V13) gets one
CREATE FUNCTION ensure_product_for_offer() RETURNS TRIGGER AS $$
BEGIN
    INSERT INTO products (id, company_id, sku, name, gtin, group_name, brand, category_id, base_unit, vat_rate,
                          batch_policy, min_shelf_days, unit_cost, weight_kg, gross_weight_kg, dimensions_mm,
                          status, created_at, updated_at)
    SELECT NEW.id, NEW.seller_company_id, NEW.sku, m.name, m.gtin, '', m.brand, m.category_id,
           product_unit_code(NEW.unit), '23', NEW.batch_policy, NEW.min_shelf_days, NEW.unit_cost, NEW.weight_kg,
           NEW.gross_weight_kg, NEW.dimensions_mm, 'ACTIVE', NEW.created_at, NEW.updated_at
    FROM master_products m
    WHERE m.id = NEW.master_product_id
    ON CONFLICT DO NOTHING;  -- id or (company_id, sku) taken: the offer then fails cleanly on fk_offers_product
    RETURN NEW;
END
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_offers_ensure_product
    BEFORE INSERT ON offers
    FOR EACH ROW EXECUTE FUNCTION ensure_product_for_offer();
