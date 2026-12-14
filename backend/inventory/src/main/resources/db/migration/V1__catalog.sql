-- inventory: master catalog, categories, seller offers (vault 33, WP-05/WP-26).
-- JSON blobs are stored as TEXT (written/read by the service with Jackson) to stay ORM-agnostic.

CREATE TABLE categories (
    id          VARCHAR(64)  PRIMARY KEY,           -- stable slug, e.g. 'packaging', 'packaging-foils'
    parent_id   VARCHAR(64)  REFERENCES categories (id),
    name        VARCHAR(255) NOT NULL,
    sort_order  INT          NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_categories_parent ON categories (parent_id);

-- Local read model of seller companies (owner: users). Filled by seed / UserEvents; shown on offers.
CREATE TABLE seller_profiles (
    company_id    UUID         PRIMARY KEY,
    name          VARCHAR(255) NOT NULL,
    city          VARCHAR(128) NOT NULL DEFAULT '',
    nip           VARCHAR(32)  NOT NULL DEFAULT '',
    score         INT          NOT NULL DEFAULT 80,
    orders_count  INT          NOT NULL DEFAULT 0,
    verified      BOOLEAN      NOT NULL DEFAULT TRUE
);

CREATE TABLE master_products (
    id                 UUID          PRIMARY KEY,
    name               VARCHAR(255)  NOT NULL,
    name_normalized    VARCHAR(255)  NOT NULL,
    gtin               VARCHAR(14),
    brand              VARCHAR(128)  NOT NULL DEFAULT '',
    category_id        VARCHAR(64)   NOT NULL REFERENCES categories (id),
    status             VARCHAR(16)   NOT NULL,
    merged_into_id     UUID          REFERENCES master_products (id),
    phasing_out        BOOLEAN       NOT NULL DEFAULT FALSE,
    provisional_until  TIMESTAMPTZ,
    unit               VARCHAR(64)   NOT NULL DEFAULT 'szt.',
    params             TEXT          NOT NULL DEFAULT '[]',   -- [{label,value}]
    attributes         TEXT          NOT NULL DEFAULT '{}',   -- comparable attributes {capacity, ph, ...}
    volume_l           NUMERIC(12,3),
    application        VARCHAR(128),
    photos             INT           NOT NULL DEFAULT 0,
    pallet             VARCHAR(128)  NOT NULL DEFAULT '',
    weight_kg          NUMERIC(12,3) NOT NULL DEFAULT 0,
    verified           BOOLEAN       NOT NULL DEFAULT FALSE,
    watchers           INT           NOT NULL DEFAULT 0,
    created_by_company UUID,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_master_products_status CHECK (status IN ('PROVISIONAL','ACTIVE','MERGED','REJECTED','DISCONTINUED'))
);
-- One live card per GTIN (MERGED/REJECTED keep their GTIN for redirects/history).
CREATE UNIQUE INDEX ux_master_products_gtin_live ON master_products (gtin)
    WHERE gtin IS NOT NULL AND status IN ('PROVISIONAL','ACTIVE','DISCONTINUED');
CREATE INDEX ix_master_products_category ON master_products (category_id);
CREATE INDEX ix_master_products_status ON master_products (status);

CREATE TABLE master_product_history (
    id          UUID         PRIMARY KEY,
    product_id  UUID         NOT NULL REFERENCES master_products (id),
    kind        VARCHAR(16)  NOT NULL,
    subject     VARCHAR(255),
    at          TIMESTAMPTZ  NOT NULL,
    actor       VARCHAR(128) NOT NULL
);
CREATE INDEX ix_master_product_history_product ON master_product_history (product_id, at);

CREATE TABLE offers (
    id                  UUID          PRIMARY KEY,
    master_product_id   UUID          NOT NULL REFERENCES master_products (id),
    seller_company_id   UUID          NOT NULL,
    sku                 VARCHAR(64)   NOT NULL,
    status              VARCHAR(16)   NOT NULL,
    unit                VARCHAR(64)   NOT NULL DEFAULT 'szt.',
    net_price           NUMERIC(14,2) NOT NULL,
    unit_cost           NUMERIC(14,4) NOT NULL DEFAULT 0,
    price_source        VARCHAR(16)   NOT NULL DEFAULT 'MANUAL',
    price_mode          VARCHAR(8)    NOT NULL DEFAULT 'manual',
    tiers               TEXT          NOT NULL DEFAULT '[]',   -- [{minQty, unitPrice}] ascending, first = base
    moq                 INT           NOT NULL DEFAULT 1,
    multiple            INT           NOT NULL DEFAULT 1,
    batch_policy        VARCHAR(8)    NOT NULL DEFAULT 'FEFO',
    min_shelf_days      INT           NOT NULL DEFAULT 7,
    lead_time_days      INT           NOT NULL DEFAULT 2,
    weight_kg           NUMERIC(12,3) NOT NULL DEFAULT 0,
    units_per_carton    INT           NOT NULL DEFAULT 1,
    cartons_per_pallet  INT           NOT NULL DEFAULT 1,
    gross_weight_kg     NUMERIC(12,3) NOT NULL DEFAULT 0,
    dimensions_mm       VARCHAR(64)   NOT NULL DEFAULT '',
    attributes          TEXT          NOT NULL DEFAULT '{}',
    created_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version             BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_offers_status CHECK (status IN ('DRAFT','ACTIVE','PAUSED','ARCHIVED')),
    CONSTRAINT ck_offers_price_source CHECK (price_source IN ('PRICE_LIST','MARKUP_RULE','MANUAL')),
    CONSTRAINT ck_offers_batch_policy CHECK (batch_policy IN ('FEFO','FIFO','LIFO')),
    CONSTRAINT ck_offers_qty CHECK (moq >= 1 AND multiple >= 1),
    CONSTRAINT uq_offers_seller_sku UNIQUE (seller_company_id, sku)
);
CREATE INDEX ix_offers_master ON offers (master_product_id);
CREATE INDEX ix_offers_seller ON offers (seller_company_id, status);

CREATE TABLE offer_price_history (
    id         UUID          PRIMARY KEY,
    offer_id   UUID          NOT NULL REFERENCES offers (id),
    at         TIMESTAMPTZ   NOT NULL,
    net_price  NUMERIC(14,2) NOT NULL,
    source     VARCHAR(16)   NOT NULL,
    by_user    VARCHAR(128)  NOT NULL,
    event      VARCHAR(16)   NOT NULL
);
CREATE INDEX ix_offer_price_history_offer ON offer_price_history (offer_id, at);
