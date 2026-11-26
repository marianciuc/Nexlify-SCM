-- inventory: seller pricing (vault 35, WP-28; frontend catalog/seller-pricing-types.ts):
-- markup rules, price lists, price contracts (umowy cenowe), audited margin overrides, buyer directory.

-- Local read model of buyer companies (owner: users). Resolves the contract buyer name → company id so the buyer
-- sees its contracts (GET /pricing/agreements). Filled by seed / UserEvents.
CREATE TABLE pricing_buyers (
    company_id  UUID         PRIMARY KEY,
    name        VARCHAR(255) NOT NULL
);
CREATE INDEX ix_pricing_buyers_name ON pricing_buyers (lower(name));

CREATE TABLE markup_rules (
    id                 UUID          PRIMARY KEY,
    seller_company_id  UUID          NOT NULL,
    scope              VARCHAR(16)   NOT NULL,
    target             VARCHAR(255),                 -- category prefix ("Chemia") or offer id; NULL for scope 'all'
    markup_pct         NUMERIC(7,2)  NOT NULL,
    min_margin_pct     NUMERIC(5,2)  NOT NULL,
    rounding           VARCHAR(8)    NOT NULL,
    example_cost       NUMERIC(14,2) NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_markup_rules_scope CHECK (scope IN ('category','product','all')),
    CONSTRAINT ck_markup_rules_rounding CHECK (rounding IN ('0.01','0.05','0.10','1.00')),
    CONSTRAINT ck_markup_rules_pct CHECK (markup_pct >= 0 AND min_margin_pct >= 5 AND min_margin_pct < 100)
);
CREATE INDEX ix_markup_rules_seller ON markup_rules (seller_company_id, created_at);

CREATE TABLE price_lists (
    id                 UUID          PRIMARY KEY,
    seller_company_id  UUID          NOT NULL,
    name               VARCHAR(255)  NOT NULL,
    buyers             TEXT          NOT NULL DEFAULT '[]',   -- buyer company names; [] = all buyers
    valid_from         DATE          NOT NULL,
    valid_to           DATE,
    draft              BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_price_lists_period CHECK (valid_to IS NULL OR valid_to >= valid_from)
);
CREATE INDEX ix_price_lists_seller ON price_lists (seller_company_id, created_at);

CREATE TABLE price_list_items (
    price_list_id  UUID          NOT NULL REFERENCES price_lists (id) ON DELETE CASCADE,
    position       INT           NOT NULL,
    offer_id       UUID          NOT NULL REFERENCES offers (id),
    net_price      NUMERIC(14,2) NOT NULL CHECK (net_price > 0),
    PRIMARY KEY (price_list_id, position)
);
CREATE INDEX ix_price_list_items_offer ON price_list_items (offer_id);

CREATE TABLE price_contracts (
    id                 UUID          PRIMARY KEY,
    seller_company_id  UUID          NOT NULL,
    number             VARCHAR(32)   NOT NULL,
    buyer_name         VARCHAR(255)  NOT NULL,
    buyer_company_id   UUID,                          -- resolved from pricing_buyers; NULL = unknown buyer
    valid_from         DATE          NOT NULL,
    valid_to           DATE          NOT NULL,
    ended              BOOLEAN       NOT NULL DEFAULT FALSE,
    signed_by          VARCHAR(255)  NOT NULL DEFAULT '',
    terms              VARCHAR(1024) NOT NULL DEFAULT '',
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_price_contracts_number UNIQUE (seller_company_id, number),
    CONSTRAINT ck_price_contracts_period CHECK (valid_to >= valid_from)
);
CREATE INDEX ix_price_contracts_seller ON price_contracts (seller_company_id, created_at);
CREATE INDEX ix_price_contracts_buyer ON price_contracts (buyer_company_id);

CREATE TABLE price_contract_lines (
    contract_id  UUID          NOT NULL REFERENCES price_contracts (id) ON DELETE CASCADE,
    position     INT           NOT NULL,
    offer_id     UUID          NOT NULL REFERENCES offers (id),
    net_price    NUMERIC(14,2) NOT NULL CHECK (net_price > 0),
    min_qty      INT           NOT NULL CHECK (min_qty >= 1),
    PRIMARY KEY (contract_id, position)
);
CREATE INDEX ix_price_contract_lines_offer ON price_contract_lines (offer_id);

CREATE TABLE price_contract_history (
    contract_id  UUID          NOT NULL REFERENCES price_contracts (id) ON DELETE CASCADE,
    position     INT           NOT NULL,
    at           TIMESTAMPTZ   NOT NULL,
    by_user      VARCHAR(128)  NOT NULL,
    event        VARCHAR(16)   NOT NULL,
    subject      VARCHAR(255),
    PRIMARY KEY (contract_id, position),
    CONSTRAINT ck_price_contract_history_event CHECK (event IN ('created','lineAdded','updated','ended'))
);

-- Audited margin exceptions (DLG-202, owner only). Append-only; the latest unexpired row is the active one.
CREATE TABLE offer_margin_overrides (
    id           UUID          PRIMARY KEY,
    offer_id     UUID          NOT NULL REFERENCES offers (id),
    reason       VARCHAR(16)   NOT NULL,
    valid_until  DATE          NOT NULL,
    comment      VARCHAR(1024) NOT NULL DEFAULT '',
    net_price    NUMERIC(14,2) NOT NULL,
    approved_by  VARCHAR(128)  NOT NULL,
    approved_at  TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_offer_margin_overrides_reason CHECK (reason IN ('CLEARANCE','EXPIRING_BATCH','STRATEGIC'))
);
CREATE INDEX ix_offer_margin_overrides_offer ON offer_margin_overrides (offer_id, approved_at);
