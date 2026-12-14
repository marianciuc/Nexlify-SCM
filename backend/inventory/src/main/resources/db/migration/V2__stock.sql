-- inventory: warehouses, batch-level stock, movements, reservations (vault 09 §4, 34, WP-06).

CREATE TABLE warehouses (
    id                UUID          PRIMARY KEY,
    owner_company_id  UUID          NOT NULL,
    code              VARCHAR(16)   NOT NULL,
    name              VARCHAR(255)  NOT NULL,
    address           VARCHAR(512)  NOT NULL DEFAULT '',
    lat               NUMERIC(9,6),
    lng               NUMERIC(9,6),
    docks             INT           NOT NULL DEFAULT 1,
    hours             VARCHAR(128)  NOT NULL DEFAULT '',
    zones             VARCHAR(512)  NOT NULL DEFAULT '',
    capacity_units    INT           NOT NULL DEFAULT 10000,
    active            BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    version           BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_warehouses_owner_code UNIQUE (owner_company_id, code)
);

-- Per (offer, warehouse) settings: reorder point and who is notified on StockLevelLow.
CREATE TABLE stock_levels (
    id             UUID         PRIMARY KEY,
    offer_id       UUID         NOT NULL REFERENCES offers (id),
    warehouse_id   UUID         NOT NULL REFERENCES warehouses (id),
    reorder_point  INT          NOT NULL DEFAULT 0,
    notify         TEXT         NOT NULL DEFAULT '["WSV"]',
    low_notified   BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_stock_levels UNIQUE (offer_id, warehouse_id)
);

-- One row per received batch in a warehouse = the unit of stock (FEFO/FIFO, costing, traceability).
CREATE TABLE batches (
    id                  UUID          PRIMARY KEY,
    seller_company_id   UUID          NOT NULL,
    offer_id            UUID          NOT NULL REFERENCES offers (id),
    warehouse_id        UUID          NOT NULL REFERENCES warehouses (id),
    batch_no            VARCHAR(64)   NOT NULL,
    receipt_no          VARCHAR(64)   NOT NULL DEFAULT '',
    received_at         TIMESTAMPTZ   NOT NULL,
    supplier_name       VARCHAR(255)  NOT NULL DEFAULT '',
    expires_at          DATE,
    location            VARCHAR(64)   NOT NULL DEFAULT '',
    received            INT           NOT NULL DEFAULT 0,
    on_hand             INT           NOT NULL DEFAULT 0,
    reserved            INT           NOT NULL DEFAULT 0,
    blocked             INT           NOT NULL DEFAULT 0,
    block_reason        VARCHAR(255),
    unit_cost           NUMERIC(14,4) NOT NULL DEFAULT 0,
    pending_cost_delta  NUMERIC(14,4),
    cost_corrections    INT           NOT NULL DEFAULT 0,
    status              VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
    version             BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_batches_qty CHECK (on_hand >= 0 AND reserved >= 0 AND blocked >= 0 AND reserved + blocked <= on_hand),
    CONSTRAINT ck_batches_status CHECK (status IN ('ACTIVE','BLOCKED','CONSUMED')),
    CONSTRAINT uq_batches UNIQUE (warehouse_id, offer_id, batch_no)
);
CREATE INDEX ix_batches_offer_wh ON batches (offer_id, warehouse_id);
CREATE INDEX ix_batches_seller ON batches (seller_company_id);

-- Batch card (two-way traceability: batch → documents/orders/buyers; order → batches).
CREATE TABLE batch_movements (
    id             UUID          PRIMARY KEY,
    batch_id       UUID          NOT NULL REFERENCES batches (id),
    at             TIMESTAMPTZ   NOT NULL,
    document_no    VARCHAR(64)   NOT NULL,
    document_type  VARCHAR(8)    NOT NULL,
    target         VARCHAR(255)  NOT NULL DEFAULT '',
    target_short   VARCHAR(128)  NOT NULL DEFAULT '',
    order_id       UUID,
    order_no       VARCHAR(64),
    buyer_company_id UUID,
    buyer_name     VARCHAR(255),
    delivered      BOOLEAN,
    quantity       INT           NOT NULL,
    balance_after  INT           NOT NULL,
    unit_cost      NUMERIC(14,4) NOT NULL DEFAULT 0,
    CONSTRAINT ck_batch_movements_type CHECK (document_type IN ('PZ','PZK','WZ','MM','RW','PW','INW'))
);
CREATE INDEX ix_batch_movements_batch ON batch_movements (batch_id, at);
CREATE INDEX ix_batch_movements_order ON batch_movements (order_id);

CREATE TABLE reservations (
    id                 UUID         PRIMARY KEY,
    order_id           UUID         NOT NULL,
    seller_company_id  UUID         NOT NULL,
    status             VARCHAR(16)  NOT NULL,
    expires_at         TIMESTAMPTZ,
    release_reason     VARCHAR(64),
    created_at         TIMESTAMPTZ  NOT NULL,
    updated_at         TIMESTAMPTZ  NOT NULL,
    version            BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_reservations_status CHECK (status IN ('ACTIVE','CONFIRMED','CONSUMED','RELEASED','EXPIRED')),
    CONSTRAINT uq_reservations_order_seller UNIQUE (order_id, seller_company_id)
);
CREATE INDEX ix_reservations_expiry ON reservations (expires_at) WHERE status = 'ACTIVE';

CREATE TABLE reservation_lines (
    id              UUID         PRIMARY KEY,
    reservation_id  UUID         NOT NULL REFERENCES reservations (id),
    offer_id        UUID         NOT NULL,
    batch_id        UUID         NOT NULL REFERENCES batches (id),
    warehouse_id    UUID         NOT NULL,
    qty             INT          NOT NULL CHECK (qty > 0),
    consumed_qty    INT          NOT NULL DEFAULT 0
);
CREATE INDEX ix_reservation_lines_res ON reservation_lines (reservation_id);
CREATE INDEX ix_reservation_lines_batch ON reservation_lines (batch_id);
