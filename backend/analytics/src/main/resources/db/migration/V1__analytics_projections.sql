-- Analytics read model (note 13 §2/§6, note 35 §8, note 36 §2-3). Facts are projections of other services'
-- events, upserted by key; out-of-order events only fill gaps (COALESCE) and never move business dates.
-- Rewritten V1: the previous V1 (hardcoded KPI tables) was never applied to a meaningful database.

CREATE TABLE company_dim (
    company_id     UUID PRIMARY KEY,
    name           VARCHAR(255),
    nip            VARCHAR(32),
    capabilities   VARCHAR(128),
    kyb_risk       VARCHAR(8),
    registered_at  TIMESTAMPTZ,
    verified_at    TIMESTAMPTZ,
    blocked        BOOLEAN NOT NULL DEFAULT FALSE,
    last_event_at  TIMESTAMPTZ
);

CREATE TABLE order_facts (
    order_id            UUID PRIMARY KEY,
    order_number        VARCHAR(64),
    buyer_company_id    UUID,
    seller_company_id   UUID,
    source              VARCHAR(16),
    status              VARCHAR(32),
    status_at           TIMESTAMPTZ,
    currency            VARCHAR(3) NOT NULL DEFAULT 'PLN',
    goods_net           NUMERIC(15,2),
    delivery_price_net  NUMERIC(15,2),
    solo_cost_net       NUMERIC(15,2),
    allocated_cost_net  NUMERIC(15,2),
    commission_net      NUMERIC(15,2),
    cogs_net            NUMERIC(15,2),
    submitted_at        TIMESTAMPTZ,
    paid_at             TIMESTAMPTZ,
    shipped_at          TIMESTAMPTZ,
    delivered_at        TIMESTAMPTZ,
    completed_at        TIMESTAMPTZ,
    cancelled_at        TIMESTAMPTZ,
    cancel_reason       VARCHAR(32),
    on_time             BOOLEAN,
    in_full             BOOLEAN,
    lead_time_hours     NUMERIC(10,2),
    disputed            BOOLEAN NOT NULL DEFAULT FALSE,
    dispute_upheld      BOOLEAN,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_order_facts_buyer ON order_facts (buyer_company_id, submitted_at);
CREATE INDEX idx_order_facts_seller ON order_facts (seller_company_id, submitted_at);
CREATE INDEX idx_order_facts_submitted ON order_facts (submitted_at);

CREATE TABLE order_line_facts (
    order_id        UUID NOT NULL,
    line_key        VARCHAR(64) NOT NULL,
    offer_id        VARCHAR(64),
    product_id      VARCHAR(64),
    sku             VARCHAR(128),
    product_name    VARCHAR(255),
    category_key    VARCHAR(64),
    category_label  VARCHAR(128),
    quantity        NUMERIC(14,3) NOT NULL DEFAULT 0,
    unit            VARCHAR(16),
    unit_price_net  NUMERIC(15,4),
    line_net        NUMERIC(15,2) NOT NULL DEFAULT 0,
    cogs_net        NUMERIC(15,2),
    PRIMARY KEY (order_id, line_key)
);

CREATE TABLE payment_facts (
    invoice_id          UUID PRIMARY KEY,
    order_id            UUID,
    kind                VARCHAR(16),
    issuer_company_id   UUID,
    buyer_company_id    UUID,
    gross               NUMERIC(15,2),
    paid                NUMERIC(15,2) NOT NULL DEFAULT 0,
    balance             NUMERIC(15,2),
    issued_at           TIMESTAMPTZ,
    due_at              TIMESTAMPTZ,
    paid_at             TIMESTAMPTZ,
    overdue             BOOLEAN NOT NULL DEFAULT FALSE,
    cancelled           BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_payment_facts_buyer ON payment_facts (buyer_company_id, issued_at);

CREATE TABLE shipment_facts (
    shipment_id         UUID PRIMARY KEY,
    order_id            UUID,
    trip_id             UUID,
    planning_run_id     UUID,
    solo_cost_net       NUMERIC(15,2),
    allocated_cost_net  NUMERIC(15,2),
    delivery_eta        TIMESTAMPTZ,
    picked_up_at        TIMESTAMPTZ,
    delivered_at        TIMESTAMPTZ,
    within_window       BOOLEAN,
    in_full             BOOLEAN,
    failures            INT NOT NULL DEFAULT 0,
    pickup_failures     INT NOT NULL DEFAULT 0
);
CREATE INDEX idx_shipment_facts_order ON shipment_facts (order_id);

CREATE TABLE planning_run_facts (
    planning_run_id  UUID PRIMARY KEY,
    delivery_date    DATE NOT NULL,
    shipments        INT,
    trips            INT,
    unassigned       INT,
    solo_cost_total  NUMERIC(15,2),
    plan_cost_total  NUMERIC(15,2),
    savings          NUMERIC(15,2),
    km_total         NUMERIC(12,2),
    km_solo          NUMERIC(12,2),
    co2_kg_total     NUMERIC(12,2),
    co2_kg_solo      NUMERIC(12,2),
    avg_fill_weight  NUMERIC(6,4),
    avg_fill_floor   NUMERIC(6,4),
    avg_fill_volume  NUMERIC(6,4),
    matrix_source    VARCHAR(16)
);
CREATE INDEX idx_planning_run_facts_date ON planning_run_facts (delivery_date);

CREATE TABLE trip_facts (
    trip_id           UUID PRIMARY KEY,
    planning_run_id   UUID,
    vehicle_type      VARCHAR(24),
    planned_km        NUMERIC(10,2),
    actual_km         NUMERIC(10,2),
    planned_cost      NUMERIC(15,2),
    actual_cost       NUMERIC(15,2),
    peak_fill_weight  NUMERIC(6,4),
    peak_fill_floor   NUMERIC(6,4),
    peak_fill_volume  NUMERIC(6,4),
    co2_kg            NUMERIC(10,2),
    completed_at      TIMESTAMPTZ
);

CREATE TABLE stock_facts (
    event_id           UUID PRIMARY KEY,
    event_type         VARCHAR(40) NOT NULL,
    occurred_at        TIMESTAMPTZ NOT NULL,
    seller_company_id  UUID,
    order_id           UUID,
    product_id         VARCHAR(64),
    warehouse_id       UUID,
    quantity           NUMERIC(14,3),
    cogs_net           NUMERIC(15,2)
);
CREATE INDEX idx_stock_facts_order ON stock_facts (order_id);

CREATE TABLE rfq_facts (
    rfq_id            UUID PRIMARY KEY,
    rfq_number        VARCHAR(64),
    buyer_company_id  UUID,
    published_at      TIMESTAMPTZ,
    bids              INT NOT NULL DEFAULT 0,
    awarded_at        TIMESTAMPTZ,
    awarded_total     NUMERIC(15,2),
    target_total      NUMERIC(15,2),
    cancelled_at      TIMESTAMPTZ
);

-- Latest computed scores (note 36 §2-3); previous_* drive the "score change" column and tier-change events.
CREATE TABLE risk_scores (
    company_id              UUID PRIMARY KEY,
    buyer_risk              NUMERIC(6,2),
    buyer_tier              VARCHAR(1),
    previous_buyer_risk     NUMERIC(6,2),
    seller_score            NUMERIC(6,2),
    previous_seller_score   NUMERIC(6,2),
    updated_at              TIMESTAMPTZ NOT NULL
);
