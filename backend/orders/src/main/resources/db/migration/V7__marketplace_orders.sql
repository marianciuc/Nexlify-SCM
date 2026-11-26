-- Marketplace orders model (vault note 08 §9, note 35 §11, note 36 §7, flow 42).
-- V1–V6 were a dev-only scaffold that never held meaningful data: their tables are replaced here (forward-only).
-- The outbox/processed_events/shedlock tables come from platform-commons (db/commons V0_x).

DROP TABLE IF EXISTS orders.consumed_events;
DROP TABLE IF EXISTS orders.order_status_history;
DROP TABLE IF EXISTS orders.order_items;
DROP TABLE IF EXISTS orders.price_agreements;
DROP TABLE IF EXISTS orders.orders;

CREATE SEQUENCE IF NOT EXISTS orders.order_number_seq START 1;
CREATE SEQUENCE IF NOT EXISTS orders.dispute_number_seq START 1;

CREATE TABLE orders.checkout_groups (
    id                  UUID PRIMARY KEY,
    buyer_company_id    UUID         NOT NULL,
    created_by_user_id  UUID,
    idempotency_key     VARCHAR(128),
    request_hash        VARCHAR(64)     NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX ux_checkout_groups_key ON orders.checkout_groups (buyer_company_id, idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE TABLE orders.orders (
    id                    UUID PRIMARY KEY,
    order_number          VARCHAR(32)   NOT NULL UNIQUE,
    checkout_group_id     UUID REFERENCES orders.checkout_groups (id),
    buyer_company_id      UUID          NOT NULL,
    seller_company_id     UUID          NOT NULL,
    created_by_user_id    UUID,
    placed_by             VARCHAR(128)  NOT NULL DEFAULT '',
    source                VARCHAR(16)   NOT NULL DEFAULT 'CHECKOUT',
    status                VARCHAR(32)   NOT NULL,
    currency              VARCHAR(3)       NOT NULL DEFAULT 'PLN',
    goods_net             NUMERIC(15,2) NOT NULL DEFAULT 0,
    vat_amount            NUMERIC(15,2) NOT NULL DEFAULT 0,
    delivery_price_net    NUMERIC(15,2) NOT NULL DEFAULT 0,
    total_gross           NUMERIC(15,2) NOT NULL DEFAULT 0,
    paid_gross            NUMERIC(15,2) NOT NULL DEFAULT 0,
    commission_net        NUMERIC(15,2) NOT NULL DEFAULT 0,
    delivery_location_id  VARCHAR(64)   NOT NULL,
    location_name         VARCHAR(255)  NOT NULL DEFAULT '',
    location_address      VARCHAR(255)  NOT NULL DEFAULT '',
    location_city         VARCHAR(255)  NOT NULL DEFAULT '',
    location_has_geo      BOOLEAN       NOT NULL DEFAULT true,
    delivery_window_from  TIMESTAMPTZ   NOT NULL,
    delivery_window_to    TIMESTAMPTZ   NOT NULL,
    delivery_quote_id     VARCHAR(64),
    quote_source          VARCHAR(16)   NOT NULL DEFAULT 'FALLBACK',
    seller_name           VARCHAR(255)  NOT NULL DEFAULT '',
    seller_city           VARCHAR(128)  NOT NULL DEFAULT '',
    seller_nip            VARCHAR(32)   NOT NULL DEFAULT '',
    seller_score          INT           NOT NULL DEFAULT 0,
    buyer_name            VARCHAR(255)  NOT NULL DEFAULT '',
    buyer_legal_name      VARCHAR(255)  NOT NULL DEFAULT '',
    buyer_nip             VARCHAR(32)   NOT NULL DEFAULT '',
    buyer_address         VARCHAR(255)  NOT NULL DEFAULT '',
    reservation_id        UUID,
    payment_window_hours  SMALLINT      NOT NULL DEFAULT 48,
    payment_due_at        TIMESTAMPTZ,
    risk_tier             VARCHAR(1),
    risk_review           BOOLEAN       NOT NULL DEFAULT false,
    cancel_reason         VARCHAR(64),
    cancel_message        TEXT,
    cancelled_by          VARCHAR(16),
    cancelled_at          TIMESTAMPTZ,
    payment_failure       TEXT,
    placed_at             TIMESTAMPTZ   NOT NULL,
    delivered_at          TIMESTAMPTZ,
    completed_at          TIMESTAMPTZ,
    in_full               BOOLEAN,
    on_time               BOOLEAN,
    rfq_award_id          UUID,
    version               BIGINT        NOT NULL DEFAULT 0,
    created_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT chk_orders_not_self CHECK (buyer_company_id <> seller_company_id),
    CONSTRAINT chk_orders_paid CHECK (paid_gross <= total_gross)
);
CREATE INDEX ix_orders_buyer ON orders.orders (buyer_company_id, placed_at DESC);
CREATE INDEX ix_orders_seller ON orders.orders (seller_company_id, placed_at DESC);
CREATE INDEX ix_orders_group ON orders.orders (checkout_group_id);
CREATE INDEX ix_orders_buyer_status ON orders.orders (buyer_company_id, status);

CREATE TABLE orders.order_lines (
    id                   UUID PRIMARY KEY,
    order_id             UUID          NOT NULL REFERENCES orders.orders (id) ON DELETE CASCADE,
    line_no              INT           NOT NULL,
    offer_id             VARCHAR(64)   NOT NULL,
    master_product_id    VARCHAR(64)   NOT NULL DEFAULT '',
    product_name         VARCHAR(255)  NOT NULL,
    gtin                 VARCHAR(32)   NOT NULL DEFAULT '',
    quantity             INT           NOT NULL CHECK (quantity > 0),
    unit                 VARCHAR(16)   NOT NULL DEFAULT 'szt.',
    unit_price_net       NUMERIC(12,2) NOT NULL,
    price_source         VARCHAR(16)   NOT NULL,
    vat_rate             NUMERIC(5,2)  NOT NULL DEFAULT 23,
    line_net             NUMERIC(15,2) NOT NULL,
    line_vat             NUMERIC(15,2) NOT NULL,
    commission_rate_pct  NUMERIC(5,2)  NOT NULL DEFAULT 3,
    commission_net       NUMERIC(15,2) NOT NULL DEFAULT 0,
    unit_cost_estimate   NUMERIC(12,4),
    UNIQUE (order_id, line_no)
);

CREATE TABLE orders.order_allocations (
    id            UUID PRIMARY KEY,
    order_id      UUID          NOT NULL REFERENCES orders.orders (id) ON DELETE CASCADE,
    warehouse_id  VARCHAR(64)   NOT NULL,
    offer_id      VARCHAR(64)   NOT NULL,
    batch_number  VARCHAR(100),
    quantity      NUMERIC(12,3) NOT NULL,
    expiry_date   DATE
);
CREATE INDEX ix_order_allocations_order ON orders.order_allocations (order_id);

CREATE TABLE orders.order_status_history (
    id           UUID PRIMARY KEY,
    order_id     UUID         NOT NULL REFERENCES orders.orders (id) ON DELETE CASCADE,
    from_status  VARCHAR(32),
    to_status    VARCHAR(32)  NOT NULL,
    changed_by   VARCHAR(64)  NOT NULL,
    note         VARCHAR(255) NOT NULL DEFAULT '',
    reason       VARCHAR(255),
    changed_at   TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_order_status_history_order ON orders.order_status_history (order_id, changed_at);

CREATE TABLE orders.order_saga (
    order_id               UUID PRIMARY KEY REFERENCES orders.orders (id) ON DELETE CASCADE,
    step                   VARCHAR(24)  NOT NULL,
    deadline_at            TIMESTAMPTZ,
    attempts               INT          NOT NULL DEFAULT 0,
    expected_invoice_kinds VARCHAR(64)  NOT NULL DEFAULT 'GOODS,TRANSPORT',
    pending_compensations  VARCHAR(128) NOT NULL DEFAULT '',
    last_event_id          UUID,
    version                BIGINT       NOT NULL DEFAULT 0,
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_order_saga_deadline ON orders.order_saga (deadline_at) WHERE step <> 'DONE';

CREATE TABLE orders.order_shipments (
    shipment_id      UUID PRIMARY KEY,
    order_id         UUID         NOT NULL REFERENCES orders.orders (id) ON DELETE CASCADE,
    shipment_number  VARCHAR(64)  NOT NULL DEFAULT '',
    warehouse_id     VARCHAR(64),
    status           VARCHAR(24)  NOT NULL,
    trip_id          UUID,
    trip_number      VARCHAR(64),
    driver_name      VARCHAR(128),
    pickup_eta       TIMESTAMPTZ,
    delivery_eta     TIMESTAMPTZ,
    picked_up_at     TIMESTAMPTZ,
    delivered_at     TIMESTAMPTZ,
    in_full          BOOLEAN,
    within_window    BOOLEAN,
    received_by      VARCHAR(128),
    pod_id           VARCHAR(64)
);
CREATE INDEX ix_order_shipments_order ON orders.order_shipments (order_id);

CREATE TABLE orders.order_invoices (
    invoice_id  UUID PRIMARY KEY,
    order_id    UUID          NOT NULL REFERENCES orders.orders (id) ON DELETE CASCADE,
    number      VARCHAR(64)   NOT NULL,
    kind        VARCHAR(16)   NOT NULL,
    gross       NUMERIC(15,2) NOT NULL,
    paid        NUMERIC(15,2) NOT NULL DEFAULT 0,
    status      VARCHAR(16)   NOT NULL DEFAULT 'ISSUED',
    due_at      TIMESTAMPTZ
);
CREATE INDEX ix_order_invoices_order ON orders.order_invoices (order_id);

CREATE TABLE orders.disputes (
    id                    UUID PRIMARY KEY,
    number                VARCHAR(32)   NOT NULL UNIQUE,
    order_id              UUID          NOT NULL UNIQUE REFERENCES orders.orders (id) ON DELETE CASCADE,
    opened_by             VARCHAR(16)   NOT NULL,
    reason                VARCHAR(32)   NOT NULL,
    offer_id              VARCHAR(64),
    quantity              INT           NOT NULL DEFAULT 0,
    description           TEXT          NOT NULL DEFAULT '',
    claim_gross           NUMERIC(15,2) NOT NULL DEFAULT 0,
    photos                INT           NOT NULL DEFAULT 0,
    status                VARCHAR(24)   NOT NULL DEFAULT 'OPEN',
    assignee              VARCHAR(128),
    seller_position       VARCHAR(16),
    seller_comment        TEXT,
    seller_attachments    INT           NOT NULL DEFAULT 0,
    seller_responded_at   TIMESTAMPTZ,
    decision              VARCHAR(16),
    decided_amount_gross  NUMERIC(15,2),
    justification         TEXT,
    decided_by            VARCHAR(128),
    credit_note_number    VARCHAR(64),
    opened_at             TIMESTAMPTZ   NOT NULL,
    updated_at            TIMESTAMPTZ   NOT NULL,
    resolved_at           TIMESTAMPTZ
);

CREATE TABLE orders.dispute_messages (
    id          UUID PRIMARY KEY,
    dispute_id  UUID         NOT NULL REFERENCES orders.disputes (id) ON DELETE CASCADE,
    author      VARCHAR(128) NOT NULL,
    role        VARCHAR(16)  NOT NULL,
    text        TEXT         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL
);
CREATE INDEX ix_dispute_messages_dispute ON orders.dispute_messages (dispute_id, created_at);

CREATE TABLE orders.risk_reviews (
    id              UUID PRIMARY KEY,
    order_id        UUID          NOT NULL UNIQUE REFERENCES orders.orders (id) ON DELETE CASCADE,
    rules           VARCHAR(64)   NOT NULL,          -- comma separated R1..R8
    buyer_tier      VARCHAR(1)       NOT NULL,
    buyer_score     INT           NOT NULL DEFAULT 0,
    amount_gross    NUMERIC(15,2) NOT NULL,
    held_at         TIMESTAMPTZ   NOT NULL,
    status          VARCHAR(16)   NOT NULL DEFAULT 'PENDING',
    decided_at      TIMESTAMPTZ,
    decided_by      VARCHAR(128),
    approve_condition VARCHAR(16),
    reject_reason   VARCHAR(32),
    comment         TEXT
);

CREATE TABLE orders.delivery_quotes (
    id                 UUID PRIMARY KEY,
    buyer_company_id   UUID          NOT NULL,
    seller_company_id  UUID          NOT NULL,
    location_id        VARCHAR(64)   NOT NULL,
    price_net          NUMERIC(15,2) NOT NULL,
    solo_cost_net      NUMERIC(15,2) NOT NULL,
    vehicle            VARCHAR(64)   NOT NULL,
    fallback           BOOLEAN       NOT NULL,
    earliest_date      DATE          NOT NULL,
    valid_until        TIMESTAMPTZ   NOT NULL,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now()
);

CREATE TABLE orders.price_agreements (
    id                 UUID PRIMARY KEY,
    buyer_company_id   UUID          NOT NULL,
    seller_company_id  UUID          NOT NULL,
    offer_id           VARCHAR(64)   NOT NULL,
    agreed_price_net   NUMERIC(12,2) NOT NULL,
    min_qty            INT           NOT NULL DEFAULT 1,
    valid_from         DATE          NOT NULL,
    valid_to           DATE,
    UNIQUE (buyer_company_id, seller_company_id, offer_id, valid_from)
);

-- Projections from other domains (user-events, analytics-events) used by guards and response shapes.
CREATE TABLE orders.company_directory (
    company_id    UUID PRIMARY KEY,
    name          VARCHAR(255) NOT NULL DEFAULT '',
    legal_name    VARCHAR(255) NOT NULL DEFAULT '',
    nip           VARCHAR(32)  NOT NULL DEFAULT '',
    city          VARCHAR(128) NOT NULL DEFAULT '',
    address       VARCHAR(255) NOT NULL DEFAULT '',
    status        VARCHAR(16)  NOT NULL DEFAULT 'VERIFIED'
        CHECK (status IN ('NOT_VERIFIED', 'PENDING', 'VERIFIED', 'REJECTED', 'BLOCKED')),
    created_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE orders.company_risk (
    company_id   UUID PRIMARY KEY,
    tier         VARCHAR(1)      NOT NULL CHECK (tier IN ('A', 'B', 'C', 'D')),
    score        NUMERIC(5,2),
    age_days     INT,
    computed_at  TIMESTAMPTZ  NOT NULL
);
