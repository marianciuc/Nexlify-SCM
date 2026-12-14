ALTER TABLE stock_levels ADD COLUMN updated_at TIMESTAMPTZ;
ALTER TABLE stock_levels ADD COLUMN updated_by VARCHAR(255);

CREATE TABLE stock_level_changes (
    id                 UUID        PRIMARY KEY,
    company_id         UUID        NOT NULL,
    product_id         UUID        NOT NULL,
    warehouse_id       UUID        NOT NULL,
    at                 TIMESTAMPTZ NOT NULL,
    actor_id           UUID,
    actor_email        VARCHAR(255) NOT NULL,
    source             VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    forecast_run_id    UUID,
    old_reorder_point  INT, new_reorder_point INT,
    old_max_level      INT, new_max_level     INT,
    old_reorder_qty    INT, new_reorder_qty   INT,
    CONSTRAINT ck_slc_source CHECK (source IN ('MANUAL','FORECAST','IMPORT'))
);
CREATE INDEX ix_slc_product ON stock_level_changes (company_id, product_id, at DESC);
