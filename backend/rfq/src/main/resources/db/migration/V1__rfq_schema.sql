-- RFQ service schema (note 23 §9, edition 2). Aggregates are stored as JSONB documents next to the columns used
-- for lookups and filters; the documents are written only by this service (Rfq, Bid, Counter, Award).
-- Unqualified names: Flyway runs in the service schema (spring.flyway.default-schema = rfq).

CREATE TABLE rfqs (
    id               UUID PRIMARY KEY,
    number           VARCHAR(32)  NOT NULL UNIQUE,          -- ZO/2026/11/0018
    buyer_company_id UUID         NOT NULL,
    status           VARCHAR(16)  NOT NULL,                 -- DRAFT|PUBLISHED|CLOSED|NEGOTIATING|AWARDED|CANCELLED
    scope            VARCHAR(16)  NOT NULL,                 -- CATEGORIES|INVITED|PUBLIC
    category         VARCHAR(128),                          -- top-level category of the lines (board filter)
    deadline         TIMESTAMPTZ,
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    doc              JSONB        NOT NULL
);
CREATE INDEX idx_rfqs_buyer ON rfqs (buyer_company_id, created_at DESC);
CREATE INDEX idx_rfqs_open ON rfqs (deadline) WHERE status = 'PUBLISHED';

CREATE TABLE rfq_numbers (
    prefix VARCHAR(16) PRIMARY KEY,                         -- ZO/2026/11/
    last   INT NOT NULL
);

CREATE TABLE bids (
    id                 UUID PRIMARY KEY,
    rfq_id             UUID        NOT NULL REFERENCES rfqs (id),
    seller_company_id  UUID        NOT NULL,
    status             VARCHAR(24) NOT NULL,                -- BidStatus
    revision           INT         NOT NULL DEFAULT 0,
    submitted_at       TIMESTAMPTZ,
    updated_at         TIMESTAMPTZ NOT NULL,
    doc                JSONB       NOT NULL,
    CONSTRAINT uq_bids_rfq_seller UNIQUE (rfq_id, seller_company_id)   -- I8: one active bid per seller
);
CREATE INDEX idx_bids_seller ON bids (seller_company_id, submitted_at DESC);

-- I8: every submitted revision is kept (counter answers create a new revision too).
CREATE TABLE bid_revisions (
    bid_id     UUID        NOT NULL REFERENCES bids (id),
    revision   INT         NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    doc        JSONB       NOT NULL,
    PRIMARY KEY (bid_id, revision)
);

CREATE TABLE counters (
    id                UUID PRIMARY KEY,
    rfq_id            UUID        NOT NULL REFERENCES rfqs (id),
    bid_id            UUID        NOT NULL REFERENCES bids (id),
    seller_company_id UUID        NOT NULL,
    status            VARCHAR(16) NOT NULL,                 -- OPEN|ANSWERED|EXPIRED
    due_at            TIMESTAMPTZ NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL,
    doc               JSONB       NOT NULL
);
CREATE INDEX idx_counters_seller ON counters (seller_company_id, created_at DESC);
CREATE INDEX idx_counters_open ON counters (due_at) WHERE status = 'OPEN';

-- One award = one (seller, delivery address) = one order in the orders service (note 23 §6).
CREATE TABLE awards (
    id                UUID PRIMARY KEY,
    rfq_id            UUID        NOT NULL REFERENCES rfqs (id),
    bid_id            UUID        NOT NULL REFERENCES bids (id),
    seller_company_id UUID        NOT NULL,
    status            VARCHAR(16) NOT NULL,                 -- PENDING_ORDER|ORDER_CREATED|FAILED
    order_id          UUID UNIQUE,
    created_at        TIMESTAMPTZ NOT NULL,
    doc               JSONB       NOT NULL
);
CREATE INDEX idx_awards_rfq ON awards (rfq_id, created_at);
CREATE INDEX idx_awards_seller ON awards (seller_company_id);

-- Read models fed by other services' events (user-events, analytics-events, inventory-events).
CREATE TABLE companies (
    id                 UUID PRIMARY KEY,
    name               VARCHAR(255) NOT NULL,
    legal_name         VARCHAR(255),
    city               VARCHAR(128),
    nip                VARCHAR(32),
    buyer              BOOLEAN      NOT NULL DEFAULT FALSE,
    seller             BOOLEAN      NOT NULL DEFAULT FALSE,
    verified           BOOLEAN      NOT NULL DEFAULT TRUE,
    blocked            BOOLEAN      NOT NULL DEFAULT FALSE,
    reliability        NUMERIC(5, 1),                       -- S_s 0..100, null = NEW (scored as 70)
    on_time_pct        NUMERIC(5, 1),
    claims_pct         NUMERIC(5, 1),
    lead_time_days     NUMERIC(5, 1),
    quotes_descriptive BOOLEAN      NOT NULL DEFAULT TRUE,
    categories         JSONB        NOT NULL DEFAULT '[]',
    location_id        VARCHAR(64),
    location_name      VARCHAR(255),
    location_address   VARCHAR(255),
    location_city      VARCHAR(128),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE catalog_products (
    id         UUID PRIMARY KEY,
    name       VARCHAR(255) NOT NULL,
    gtin       VARCHAR(32),
    category   VARCHAR(255),                                -- category label ("Opakowania › Folie") or id
    unit       VARCHAR(16),
    status     VARCHAR(16),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE seller_offers (
    id                UUID PRIMARY KEY,
    seller_company_id UUID        NOT NULL,
    master_product_id UUID,
    sku               VARCHAR(64),
    status            VARCHAR(16) NOT NULL,                 -- ACTIVE|PAUSED|DRAFT|ARCHIVED
    net_price         NUMERIC(14, 2),
    unit_cost         NUMERIC(14, 4),
    lead_time_days    INT,
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_seller_offers_seller ON seller_offers (seller_company_id);
CREATE INDEX idx_seller_offers_product ON seller_offers (master_product_id);
