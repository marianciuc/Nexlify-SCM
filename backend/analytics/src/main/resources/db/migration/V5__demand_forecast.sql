-- plan projection (copy of inventory V12 shape)
CREATE TABLE company_entitlements (
    company_id              UUID PRIMARY KEY,
    plan                    VARCHAR(32)  NOT NULL,
    modules                 VARCHAR(255) NOT NULL DEFAULT '',
    features                VARCHAR(255) NOT NULL DEFAULT '',
    max_warehouses          INT,
    max_users               INT,
    max_documents_per_month INT,
    version                 BIGINT       NOT NULL DEFAULT 0,
    updated_at              TIMESTAMPTZ  NOT NULL
);
INSERT INTO company_entitlements (company_id, plan, modules, features, version, updated_at)
SELECT company_id, 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', 0, now()
FROM company_dim WHERE capabilities LIKE '%SELL%'
ON CONFLICT (company_id) DO NOTHING;

-- WZ lines of direct sales (DirectSaleIssued); reversal sets reversed_at
CREATE TABLE direct_sale_lines (
    document_id        UUID          NOT NULL,
    product_id         UUID          NOT NULL,
    company_id         UUID,                      -- null only on a placeholder created by an early reversal
    counterparty_id    UUID,
    counterparty_name  VARCHAR(255),
    warehouse_id       UUID,
    document_number    VARCHAR(32),
    sales_order_id     UUID,
    sales_order_number VARCHAR(32),
    posted_at          TIMESTAMPTZ,
    quantity           INT,
    revenue_net        NUMERIC(15,2),
    cost_net           NUMERIC(15,2),
    reversed_at        TIMESTAMPTZ,
    event_id           UUID,
    PRIMARY KEY (document_id, product_id)
);
CREATE INDEX ix_dsl_company_product ON direct_sale_lines (company_id, product_id, posted_at)
    WHERE reversed_at IS NULL;

-- PZ lines of direct purchases (DirectPurchaseReceived)
CREATE TABLE direct_purchase_lines (
    document_id           UUID          NOT NULL,
    product_id            UUID          NOT NULL,
    company_id            UUID,
    supplier_id           UUID,
    supplier_name         VARCHAR(255),
    warehouse_id          UUID,
    document_number       VARCHAR(32),
    purchase_order_id     UUID,
    purchase_order_number VARCHAR(32),
    order_date            DATE,
    sent_at               TIMESTAMPTZ,
    expected_date         DATE,
    posted_at             TIMESTAMPTZ,
    quantity              INT,
    amount_net            NUMERIC(15,2),
    reversed_at           TIMESTAMPTZ,
    event_id              UUID,
    PRIMARY KEY (document_id, product_id)
);
CREATE INDEX ix_dpl_company_product ON direct_purchase_lines (company_id, product_id, posted_at)
    WHERE reversed_at IS NULL;
CREATE INDEX ix_dpl_company_supplier ON direct_purchase_lines (company_id, supplier_id, posted_at)
    WHERE reversed_at IS NULL;

-- product identity and stock history from the inventory snapshot
CREATE TABLE product_dim (
    company_id  UUID         NOT NULL,
    product_id  UUID         NOT NULL,
    sku         VARCHAR(64)  NOT NULL,
    name        VARCHAR(255) NOT NULL,
    base_unit   VARCHAR(16)  NOT NULL,
    group_name  VARCHAR(128),
    status      VARCHAR(16)  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (company_id, product_id)
);
CREATE TABLE stock_snapshots (
    company_id     UUID          NOT NULL,
    product_id     UUID          NOT NULL,
    snapshot_date  DATE          NOT NULL,
    on_hand        INT           NOT NULL,
    available      INT           NOT NULL,
    on_order       INT           NOT NULL,
    value_net      NUMERIC(15,2) NOT NULL,
    PRIMARY KEY (company_id, product_id, snapshot_date)
);

CREATE TABLE forecast_settings (
    company_id              UUID         PRIMARY KEY,
    service_level           NUMERIC(4,3) NOT NULL DEFAULT 0.950,
    review_weeks            INT          NOT NULL DEFAULT 2,
    overstock_weeks         INT          NOT NULL DEFAULT 12,
    dead_stock_days         INT          NOT NULL DEFAULT 90,
    default_lead_time_days  INT          NOT NULL DEFAULT 14,
    version                 BIGINT       NOT NULL DEFAULT 0,
    updated_at              TIMESTAMPTZ  NOT NULL,
    updated_by_id           UUID,
    updated_by_email        VARCHAR(255),
    CONSTRAINT ck_fs_service_level CHECK (service_level IN (0.900, 0.950, 0.975, 0.990)),
    CONSTRAINT ck_fs_review CHECK (review_weeks BETWEEN 1 AND 8),
    CONSTRAINT ck_fs_overstock CHECK (overstock_weeks BETWEEN 4 AND 52),
    CONSTRAINT ck_fs_dead CHECK (dead_stock_days BETWEEN 30 AND 365),
    CONSTRAINT ck_fs_lead CHECK (default_lead_time_days BETWEEN 1 AND 180)
);
CREATE TABLE forecast_product_settings (
    company_id          UUID        NOT NULL,
    product_id          UUID        NOT NULL,
    lead_time_days      INT,
    excluded            BOOLEAN     NOT NULL DEFAULT FALSE,
    note                VARCHAR(500),
    version             BIGINT      NOT NULL DEFAULT 0,
    updated_at          TIMESTAMPTZ NOT NULL,
    updated_by_id       UUID,
    updated_by_email    VARCHAR(255),
    PRIMARY KEY (company_id, product_id),
    CONSTRAINT ck_fps_lead CHECK (lead_time_days IS NULL OR lead_time_days BETWEEN 1 AND 180)
);

CREATE TABLE forecast_runs (
    id                  UUID         PRIMARY KEY,
    company_id          UUID         NOT NULL,
    trigger             VARCHAR(16)  NOT NULL,
    scope_product_id    UUID,                         -- set for trigger PRODUCT
    status              VARCHAR(16)  NOT NULL,
    started_at          TIMESTAMPTZ  NOT NULL,
    finished_at         TIMESTAMPTZ,
    as_of_week          DATE         NOT NULL,        -- Monday of the last complete week
    snapshot_at         TIMESTAMPTZ,
    products            INT          NOT NULL DEFAULT 0,
    settings            JSONB        NOT NULL,
    error               TEXT,
    requested_by_id     UUID,
    requested_by_email  VARCHAR(255) NOT NULL,        -- 'system' for the nightly job
    CONSTRAINT ck_fr_trigger CHECK (trigger IN ('NIGHTLY','MANUAL','SETTINGS','PRODUCT')),
    CONSTRAINT ck_fr_status CHECK (status IN ('RUNNING','OK','FAILED'))
);
CREATE INDEX ix_fr_company ON forecast_runs (company_id, started_at DESC);

CREATE TABLE forecast_results (
    run_id              UUID          NOT NULL REFERENCES forecast_runs (id) ON DELETE CASCADE,
    company_id          UUID          NOT NULL,
    product_id          UUID          NOT NULL,
    status              VARCHAR(16)   NOT NULL,       -- §5.9
    demand_class        VARCHAR(16),                  -- SMOOTH|ERRATIC|INTERMITTENT|LUMPY
    method              VARCHAR(16),                  -- MA4|SES|SES_SEASONAL|SBA
    alpha               NUMERIC(4,2),
    history_weeks       INT           NOT NULL,
    velocity_4w         NUMERIC(12,2),
    velocity_13w        NUMERIC(12,2),
    velocity_52w        NUMERIC(12,2),
    last_sale_at        TIMESTAMPTZ,
    forecast_weekly     NUMERIC(12,2),                -- mean of weeks 1..⌈L⌉
    forecast            JSONB,                        -- 12 × {week, value, lo80, hi80}
    backtest            JSONB,                        -- k × {week, actual, forecast} of the chosen method
    candidates          JSONB,                        -- per method: wape, bias, mase, alpha
    seasonal_indices    JSONB,                        -- 12 values or null
    wape                NUMERIC(7,4),
    bias                NUMERIC(7,4),
    mase                NUMERIC(7,4),
    baseline_wape       NUMERIC(7,4),
    sigma_e             NUMERIC(12,4),
    lead_time_days      NUMERIC(6,2),
    lead_time_sd_days   NUMERIC(6,2),
    lead_time_source    VARCHAR(20),                  -- OVERRIDE|OBSERVED_PRODUCT|OBSERVED_SUPPLIER|DEFAULT
    lead_time_obs       INT,
    supplier_id         UUID,
    supplier_name       VARCHAR(255),
    dlt                 NUMERIC(12,2),
    safety_stock        NUMERIC(12,2),
    reorder_point       INT,
    order_up_to         INT,
    available           INT,
    on_order            INT,
    suggested_qty       INT,
    cover_weeks         NUMERIC(8,2),
    excess_qty          INT,
    excess_value        NUMERIC(15,2),
    current_rop_total   INT,                          -- Σ stock_levels.reorder_point
    purchased_26w       INT,
    sold_26w            INT,
    purchase_verdict    VARCHAR(16),                  -- TOO_MUCH|TOO_LITTLE|BALANCED|null
    PRIMARY KEY (run_id, product_id)
);
CREATE INDEX ix_fres_latest ON forecast_results (company_id, product_id, run_id);

CREATE TABLE forecast_audit (
    id           BIGSERIAL    PRIMARY KEY,
    at           TIMESTAMPTZ  NOT NULL,
    company_id   UUID         NOT NULL,
    actor_id     UUID,
    actor_email  VARCHAR(255) NOT NULL,
    action       VARCHAR(32)  NOT NULL,
    product_id   UUID,
    details      JSONB        NOT NULL
);
CREATE INDEX ix_fa_company ON forecast_audit (company_id, at DESC);
