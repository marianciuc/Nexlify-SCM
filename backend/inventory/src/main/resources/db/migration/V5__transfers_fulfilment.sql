-- inventory: inter-warehouse transfers (MM), rebalancing, fulfilment queue (picking, SSCC) and dock-slot projection
-- (vault 39 §4–§6, 34 §4, 48, 38 §4; WP-34, WP-33).

-- ---------------------------------------------------------------- transfers (MM− at source, MM+ at destination)
CREATE TABLE stock_transfers (
    id                 UUID          PRIMARY KEY,
    owner_company_id   UUID          NOT NULL,
    number             VARCHAR(32)   NOT NULL,
    from_warehouse_id  UUID          NOT NULL REFERENCES warehouses (id),
    to_warehouse_id    UUID          NOT NULL REFERENCES warehouses (id),
    offer_id           UUID          NOT NULL REFERENCES offers (id),
    product_name       VARCHAR(255)  NOT NULL,
    quantity           INT           NOT NULL CHECK (quantity > 0),
    received_quantity  INT           CHECK (received_quantity >= 0),
    discrepancy_note   VARCHAR(1000),
    status             VARCHAR(32)   NOT NULL,
    source             VARCHAR(16)   NOT NULL DEFAULT 'MANUAL',
    proposal_id        UUID,
    price_net          NUMERIC(15,2) NOT NULL,
    unit_cost_before   NUMERIC(14,4) NOT NULL,
    unit_cost_after    NUMERIC(14,4) NOT NULL,
    needed_by          DATE,
    created_at         TIMESTAMPTZ   NOT NULL,
    created_by         VARCHAR(255)  NOT NULL,
    trip_no            VARCHAR(32),
    trip_note          VARCHAR(255),
    run_no             VARCHAR(32),
    driver_name        VARCHAR(255),
    vehicle_plate      VARCHAR(32),
    vehicle_type       VARCHAR(8),
    scheduled_at       TIMESTAMPTZ,
    issued_at          TIMESTAMPTZ,
    departed_at        TIMESTAMPTZ,
    eta                TIMESTAMPTZ,
    received_at        TIMESTAMPTZ,
    mm_out             VARCHAR(64),
    mm_in              VARCHAR(64),
    fail_reason        VARCHAR(64),
    updated_at         TIMESTAMPTZ   NOT NULL,
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_stock_transfers_number UNIQUE (owner_company_id, number),
    CONSTRAINT ck_stock_transfers_wh CHECK (from_warehouse_id <> to_warehouse_id),
    CONSTRAINT ck_stock_transfers_status CHECK (status IN ('PROPOSED','PLANNED','SCHEDULED','IN_TRANSIT','RECEIVED',
        'RECEIVED_WITH_DISCREPANCY','DISMISSED','FAILED','CANCELLED')),
    CONSTRAINT ck_stock_transfers_source CHECK (source IN ('MANUAL','REBALANCE')),
    CONSTRAINT ck_stock_transfers_vehicle CHECK (vehicle_type IS NULL OR vehicle_type IN ('VAN','TRUCK','SEMI'))
);
CREATE INDEX ix_stock_transfers_owner ON stock_transfers (owner_company_id, created_at DESC);

-- Source batches of a transfer (FEFO split). Until dispatch the qty is held as `batches.reserved` on the source batch;
-- dispatch (MM−) removes it from on_hand; receipt (MM+) lands received_qty on dest_batch_id (same batch_no/expiry/cost).
CREATE TABLE stock_transfer_lines (
    id               UUID  PRIMARY KEY,
    transfer_id      UUID  NOT NULL REFERENCES stock_transfers (id),
    seq              INT   NOT NULL,
    source_batch_id  UUID  NOT NULL REFERENCES batches (id),
    qty              INT   NOT NULL CHECK (qty > 0),
    received_qty     INT   CHECK (received_qty >= 0),
    dest_batch_id    UUID  REFERENCES batches (id)
);
CREATE INDEX ix_stock_transfer_lines_transfer ON stock_transfer_lines (transfer_id);

-- ---------------------------------------------------------------- rebalancing (vault 39 §4)
CREATE TABLE rebalance_proposals (
    id                  UUID          PRIMARY KEY,
    owner_company_id    UUID          NOT NULL,
    offer_id            UUID          NOT NULL REFERENCES offers (id),
    product_name        VARCHAR(255)  NOT NULL,
    from_warehouse_id   UUID          NOT NULL REFERENCES warehouses (id),
    to_warehouse_id     UUID          NOT NULL REFERENCES warehouses (id),
    qty                 INT           NOT NULL CHECK (qty > 0),
    cover_from          NUMERIC(8,1)  NOT NULL,
    cover_to            NUMERIC(8,1)  NOT NULL,
    on_hand_from        INT,
    on_hand_to          INT,
    cover_after         NUMERIC(8,1),
    benefit_net         NUMERIC(15,2) NOT NULL,
    transfer_price_net  NUMERIC(15,2) NOT NULL,
    valid_until         TIMESTAMPTZ   NOT NULL,
    status              VARCHAR(12)   NOT NULL DEFAULT 'PROPOSED',
    reject_reason       VARCHAR(64),
    reject_comment      VARCHAR(1000),
    suppressed_until    TIMESTAMPTZ,
    transfer_id         UUID          REFERENCES stock_transfers (id),
    created_at          TIMESTAMPTZ   NOT NULL,
    decided_at          TIMESTAMPTZ,
    decided_by          VARCHAR(64),
    version             BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_rebalance_status CHECK (status IN ('PROPOSED','ACCEPTED','REJECTED','EXPIRED'))
);
CREATE INDEX ix_rebalance_open ON rebalance_proposals (owner_company_id) WHERE status = 'PROPOSED';

CREATE TABLE rebalance_settings (
    owner_company_id   UUID         PRIMARY KEY,
    min_cover_days     INT          NOT NULL,
    max_cover_days     INT          NOT NULL,
    target_cover_days  INT          NOT NULL,
    auto_propose       BOOLEAN      NOT NULL,
    updated_at         TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_rebalance_settings CHECK (min_cover_days > 0 AND min_cover_days < target_cover_days
        AND target_cover_days <= max_cover_days)
);

-- ---------------------------------------------------------------- fulfilment queue (projection of paid orders)
-- Order metadata from order-events (OrderSubmitted …); may arrive before or after the reservation is confirmed.
CREATE TABLE fulfilment_order_refs (
    order_id           UUID          PRIMARY KEY,
    order_number       VARCHAR(64),
    buyer_company_id   UUID,
    buyer_name         VARCHAR(255),
    delivery_start     TIMESTAMPTZ,
    delivery_end       TIMESTAMPTZ,
    delivery_city      VARCHAR(128),
    cancelled          BOOLEAN       NOT NULL DEFAULT FALSE,
    updated_at         TIMESTAMPTZ   NOT NULL
);

CREATE TABLE fulfilment_orders (
    id                 UUID          PRIMARY KEY,
    order_id           UUID          NOT NULL,
    seller_company_id  UUID          NOT NULL,
    reservation_id     UUID,
    order_number       VARCHAR(64)   NOT NULL,
    buyer_company_id   UUID,
    buyer_name         VARCHAR(255)  NOT NULL DEFAULT '',
    warehouse_id       UUID          NOT NULL REFERENCES warehouses (id),
    delivery_start     TIMESTAMPTZ,
    delivery_end       TIMESTAMPTZ,
    cutoff_at          TIMESTAMPTZ,
    delivery_city      VARCHAR(128),
    status             VARCHAR(24)   NOT NULL,
    wz_number          VARCHAR(64),
    started_at         TIMESTAMPTZ,
    ready_at           TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL,
    updated_at         TIMESTAMPTZ   NOT NULL,
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT uq_fulfilment_orders UNIQUE (order_id, seller_company_id),
    CONSTRAINT ck_fulfilment_orders_status CHECK (status IN ('PAID','IN_PROCESSING','READY_FOR_PLANNING','CANCELLED'))
);
CREATE INDEX ix_fulfilment_orders_seller ON fulfilment_orders (seller_company_id, order_number);

CREATE TABLE fulfilment_lines (
    id                    UUID          PRIMARY KEY,
    fulfilment_order_id   UUID          NOT NULL REFERENCES fulfilment_orders (id),
    seq                   INT           NOT NULL,
    reservation_line_id   UUID,
    offer_id              UUID          NOT NULL REFERENCES offers (id),
    batch_id              UUID          NOT NULL REFERENCES batches (id),
    quantity              INT           NOT NULL CHECK (quantity > 0),
    picked                INT           NOT NULL DEFAULT 0 CHECK (picked >= 0),
    packed                INT           NOT NULL DEFAULT 0 CHECK (packed >= 0),
    fefo                  BOOLEAN       NOT NULL DEFAULT TRUE,
    deviation_reason      VARCHAR(255),
    CONSTRAINT ck_fulfilment_lines_qty CHECK (picked <= quantity AND packed <= picked)
);
CREATE INDEX ix_fulfilment_lines_order ON fulfilment_lines (fulfilment_order_id);

CREATE TABLE handling_units (
    sscc                  VARCHAR(18)   PRIMARY KEY,
    fulfilment_order_id   UUID          NOT NULL REFERENCES fulfilment_orders (id),
    type                  VARCHAR(12)   NOT NULL,
    contents              VARCHAR(1000) NOT NULL,
    weight_kg             NUMERIC(10,2) NOT NULL,
    created_at            TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_handling_units_type CHECK (type IN ('EUR_PALLET','BOX'))
);
CREATE INDEX ix_handling_units_order ON handling_units (fulfilment_order_id);

-- Serial reference of SSCC (GS1 AI 00): extension digit + company prefix + this serial + mod-10 check digit.
CREATE SEQUENCE sscc_serial_seq START WITH 4300 INCREMENT BY 1;

-- ---------------------------------------------------------------- dock slots (projection; fed by logistics trips)
CREATE TABLE dock_plans (
    warehouse_id   UUID         NOT NULL REFERENCES warehouses (id),
    day            DATE         NOT NULL,
    plan_no        VARCHAR(32)  NOT NULL,
    confirm_by     TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (warehouse_id, day)
);

CREATE TABLE dock_bookings (
    id                 VARCHAR(64)   PRIMARY KEY,
    owner_company_id   UUID          NOT NULL,
    warehouse_id       UUID          NOT NULL REFERENCES warehouses (id),
    day                DATE          NOT NULL,
    dock_no            INT           NOT NULL CHECK (dock_no > 0),
    start_at           TIMESTAMPTZ   NOT NULL,
    end_at             TIMESTAMPTZ   NOT NULL,
    document_no        VARCHAR(64)   NOT NULL,
    status             VARCHAR(16)   NOT NULL,
    trip_no            VARCHAR(32),
    vehicle_plate      VARCHAR(32),
    vehicle_type       VARCHAR(8),
    driver_name        VARCHAR(255),
    unit_count         INT,
    requested_start    TIMESTAMPTZ,
    requested_end      TIMESTAMPTZ,
    requested_reason   VARCHAR(500),
    seal_no            VARCHAR(64),
    short_reason       VARCHAR(500),
    storekeeper_name   VARCHAR(255),
    completed_at       TIMESTAMPTZ,
    plan_json          TEXT,
    documents_json     TEXT,
    version            BIGINT        NOT NULL DEFAULT 0,
    CONSTRAINT ck_dock_bookings_window CHECK (end_at > start_at),
    CONSTRAINT ck_dock_bookings_status CHECK (status IN ('PROPOSED','CONFIRMED','IN_LOADING','LOADED','SHORT_LOADED','CANCELLED')),
    CONSTRAINT ck_dock_bookings_vehicle CHECK (vehicle_type IS NULL OR vehicle_type IN ('VAN','TRUCK','SEMI'))
);
CREATE INDEX ix_dock_bookings_wh_day ON dock_bookings (warehouse_id, day);

CREATE TABLE dock_units (
    id          UUID          PRIMARY KEY,
    booking_id  VARCHAR(64)   NOT NULL REFERENCES dock_bookings (id),
    seq         INT           NOT NULL,
    sscc        VARCHAR(20)   NOT NULL,
    label       VARCHAR(64)   NOT NULL,
    stop        INT           NOT NULL,
    weight_kg   NUMERIC(10,2) NOT NULL,
    scanned     BOOLEAN       NOT NULL DEFAULT FALSE,
    scanned_at  TIMESTAMPTZ,
    CONSTRAINT uq_dock_units UNIQUE (booking_id, sscc)
);

CREATE TABLE dock_foreign_scans (
    id          UUID          PRIMARY KEY,
    booking_id  VARCHAR(64)   NOT NULL REFERENCES dock_bookings (id),
    sscc        VARCHAR(64)   NOT NULL,
    code        VARCHAR(16)   NOT NULL,
    stop        INT,
    scanned_at  TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_dock_foreign_scans UNIQUE (booking_id, sscc),
    CONSTRAINT ck_dock_foreign_scans_code CHECK (code IN ('HU_UNKNOWN','HU_WRONG_STOP'))
);
