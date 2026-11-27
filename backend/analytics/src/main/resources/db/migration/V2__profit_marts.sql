-- Profit marts (BL-52; note 35 §5, §8, §11; note 07 analytics V3 "profit_facts, platform_revenue_facts").
-- Built only from events (ADR-018) by ProfitMartProjector under its own consumer group, so a fresh install
-- backfills by replaying the retained topics from offset 0. Deviations from the note 35 §11 sketch:
--   * offer/product/category ids are VARCHAR(64) (order_line_facts convention: producers send string ids);
--   * qty is NUMERIC(14,3) (fractional units such as kg are allowed by orders);
--   * buyer_company_id is nullable (a malformed upstream event must not poison the partition);
--   * staging tables (profit_order_stage, profit_cost_entries, profit_shipment_costs, batch_cost_dim) make the
--     marts independent of the arrival order of events from different topics: every handler records its input,
--     then the order is re-derived (ProfitMartProjector#refresh).

CREATE TABLE profit_facts (
    order_id           UUID          NOT NULL,
    line_no            SMALLINT      NOT NULL,
    seller_company_id  UUID          NOT NULL,
    buyer_company_id   UUID,
    offer_id           VARCHAR(64),
    master_product_id  VARCHAR(64),
    category_id        VARCHAR(64),
    product_name       VARCHAR(255),
    unit               VARCHAR(16),
    qty                NUMERIC(14,3) NOT NULL,
    goods_net          NUMERIC(15,2) NOT NULL,
    cogs_estimate      NUMERIC(15,2),
    cogs_actual        NUMERIC(15,2),
    cogs_adjustment    NUMERIC(15,2) NOT NULL DEFAULT 0,
    commission_net     NUMERIC(15,2) NOT NULL DEFAULT 0,
    price_source       VARCHAR(12),
    batches            VARCHAR(255),
    seller_profit      NUMERIC(15,2) GENERATED ALWAYS AS
                           (goods_net - COALESCE(cogs_actual, cogs_estimate, 0) - cogs_adjustment - commission_net) STORED,
    order_date         DATE          NOT NULL,
    completed_at       TIMESTAMPTZ,
    PRIMARY KEY (order_id, line_no)
);
CREATE INDEX ix_profit_seller_date ON profit_facts (seller_company_id, order_date);

CREATE TABLE platform_revenue_facts (
    order_id             UUID PRIMARY KEY,
    order_number         VARCHAR(64),
    seller_company_id    UUID,
    buyer_company_id     UUID,
    source               VARCHAR(16),
    placed_at            TIMESTAMPTZ   NOT NULL,
    goods_net            NUMERIC(15,2) NOT NULL DEFAULT 0,
    -- snapshot from OrderSubmitted; commission_net below prefers CommissionAccrued / OrderCompleted
    commission_snapshot  NUMERIC(15,2),
    commission_net       NUMERIC(15,2) NOT NULL DEFAULT 0,
    delivery_price_net   NUMERIC(15,2) NOT NULL DEFAULT 0,
    delivery_solo_cost   NUMERIC(15,2),
    delivery_alloc_cost  NUMERIC(15,2),
    logistics_margin     NUMERIC(15,2) GENERATED ALWAYS AS (delivery_price_net - delivery_alloc_cost) STORED,
    order_date           DATE          NOT NULL,
    completed_at         TIMESTAMPTZ,
    cancelled_at         TIMESTAMPTZ,
    origin               VARCHAR(8)    NOT NULL DEFAULT 'EVENT' CHECK (origin IN ('EVENT', 'SEED'))
);
CREATE INDEX ix_platform_revenue_date ON platform_revenue_facts (order_date);
CREATE INDEX ix_platform_revenue_seller ON platform_revenue_facts (seller_company_id, order_date);

-- Order-level facts that may arrive before OrderSubmitted (other topics, other partitions).
CREATE TABLE profit_order_stage (
    order_id            UUID PRIMARY KEY,
    commission_accrued  NUMERIC(15,2),
    commission_closed   NUMERIC(15,2),
    completed_at        TIMESTAMPTZ,
    cancelled_at        TIMESTAMPTZ
);

-- StockConsumed movements (kind CONSUMED) and CostAdjusted order shares (kind ADJUSTMENT).
CREATE TABLE profit_cost_entries (
    event_id      UUID          NOT NULL,
    entry_no      INT           NOT NULL,
    kind          VARCHAR(12)   NOT NULL CHECK (kind IN ('CONSUMED', 'ADJUSTMENT')),
    order_id      UUID          NOT NULL,
    offer_id      VARCHAR(64),
    batch_number  VARCHAR(64),
    qty           NUMERIC(14,3),
    amount        NUMERIC(15,4),
    event_total   NUMERIC(15,2),
    occurred_at   TIMESTAMPTZ   NOT NULL,
    PRIMARY KEY (event_id, entry_no)
);
CREATE INDEX ix_profit_cost_entries_order ON profit_cost_entries (order_id);

-- C_solo / C_alloc per order shipment (ShipmentPlanned, latest plan wins).
CREATE TABLE profit_shipment_costs (
    shipment_id         UUID PRIMARY KEY,
    order_id            UUID NOT NULL,
    solo_cost_net       NUMERIC(15,2),
    allocated_cost_net  NUMERIC(15,2)
);
CREATE INDEX ix_profit_shipment_costs_order ON profit_shipment_costs (order_id);

-- Landed unit cost per batch (StockReceived): splits a multi-offer StockConsumed.cogsNet by movement.
CREATE TABLE batch_cost_dim (
    offer_id       VARCHAR(64)   NOT NULL,
    batch_number   VARCHAR(64)   NOT NULL,
    unit_cost_net  NUMERIC(15,4) NOT NULL,
    received_qty   NUMERIC(14,3),
    received_at    TIMESTAMPTZ,
    PRIMARY KEY (offer_id, batch_number)
);
