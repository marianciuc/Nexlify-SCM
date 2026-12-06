-- WS-2: sale prices of direct sales: base price on the product, trade price lists with quantity tiers, individual
-- prices per counterparty. Prices are net PLN per BASE unit; min_qty is in base units as well.
ALTER TABLE products ADD COLUMN sale_price_net NUMERIC(15,4) CHECK (sale_price_net >= 0);

CREATE TABLE trade_price_lists (
    id          UUID         PRIMARY KEY,
    company_id  UUID         NOT NULL,
    name        VARCHAR(128) NOT NULL,
    valid_from  DATE,
    valid_to    DATE,
    active      BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version     BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT uq_trade_price_lists_company_name UNIQUE (company_id, name),
    CONSTRAINT ck_trade_price_lists_period CHECK (valid_to IS NULL OR valid_from IS NULL OR valid_to >= valid_from)
);

CREATE TABLE trade_price_list_items (
    id             UUID          PRIMARY KEY,
    price_list_id  UUID          NOT NULL REFERENCES trade_price_lists (id) ON DELETE CASCADE,
    product_id     UUID          NOT NULL REFERENCES products (id),
    min_qty        INT           NOT NULL DEFAULT 1 CHECK (min_qty >= 0),
    net_price      NUMERIC(15,4) NOT NULL CHECK (net_price >= 0),
    CONSTRAINT uq_trade_price_list_items_tier UNIQUE (price_list_id, product_id, min_qty)
);
CREATE INDEX ix_trade_price_list_items_product ON trade_price_list_items (product_id);

CREATE TABLE counterparty_prices (
    id               UUID          PRIMARY KEY,
    counterparty_id  UUID          NOT NULL REFERENCES counterparties (id),
    product_id       UUID          NOT NULL REFERENCES products (id),
    min_qty          INT           NOT NULL DEFAULT 1 CHECK (min_qty >= 0),
    net_price        NUMERIC(15,4) NOT NULL CHECK (net_price >= 0),
    valid_from       DATE,
    valid_to         DATE,
    CONSTRAINT ck_counterparty_prices_period CHECK (valid_to IS NULL OR valid_from IS NULL OR valid_to >= valid_from)
);
-- a unique index (not a constraint) so that a missing valid_from counts as one value: NULLs are never equal
CREATE UNIQUE INDEX uq_counterparty_prices_tier
    ON counterparty_prices (counterparty_id, product_id, min_qty, COALESCE(valid_from, DATE '0001-01-01'));
CREATE INDEX ix_counterparty_prices_product ON counterparty_prices (product_id);

-- price_list_id was a bare UUID until now; a value that names no price list cannot stay once the FK exists
UPDATE counterparties SET price_list_id = NULL
WHERE price_list_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM trade_price_lists l WHERE l.id = counterparties.price_list_id);
ALTER TABLE counterparties ADD CONSTRAINT fk_counterparties_price_list
    FOREIGN KEY (price_list_id) REFERENCES trade_price_lists (id);
CREATE INDEX ix_counterparties_price_list ON counterparties (price_list_id) WHERE price_list_id IS NOT NULL;
