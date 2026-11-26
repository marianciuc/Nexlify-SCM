-- Logistic service schema (vault 07 §5, 10 §7, 21, 38). Unqualified names: the connection runs with
-- currentSchema=logistic and Flyway default-schema=logistic. Replaces the never-applied dev draft.

CREATE TABLE depots (
    id                  UUID PRIMARY KEY,
    carrier_company_id  UUID         NOT NULL,
    code                VARCHAR(16)  NOT NULL,
    name                VARCHAR(128) NOT NULL,
    address             VARCHAR(255) NOT NULL,
    lat                 DOUBLE PRECISION NOT NULL,
    lng                 DOUBLE PRECISION NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_depots_code UNIQUE (carrier_company_id, code)
);

CREATE TABLE vehicle_types (
    code            VARCHAR(32)  PRIMARY KEY,
    label           VARCHAR(64)  NOT NULL,
    plan_class      VARCHAR(8)   NOT NULL CHECK (plan_class IN ('VAN', 'TRUCK', 'SEMI')),
    payload_kg      INT          NOT NULL CHECK (payload_kg > 0),
    pallets         INT          NOT NULL CHECK (pallets > 0),
    ldm             DOUBLE PRECISION NOT NULL,
    length_mm       INT          NOT NULL,
    width_mm        INT          NOT NULL,
    height_mm       INT          NOT NULL,
    volume_m3       DOUBLE PRECISION NOT NULL,
    profile         VARCHAR(16)  NOT NULL,
    fixed_cost      NUMERIC(10, 2) NOT NULL,
    rate_per_km     NUMERIC(10, 2) NOT NULL,
    rate_per_hour   NUMERIC(10, 2) NOT NULL,
    co2_per_km      DOUBLE PRECISION NOT NULL,
    seal_required   BOOLEAN      NOT NULL DEFAULT false,
    optional        BOOLEAN      NOT NULL DEFAULT false,
    sort_order      INT          NOT NULL DEFAULT 0
);

CREATE TABLE vehicles (
    id                  UUID PRIMARY KEY,
    slug                VARCHAR(32)  NOT NULL UNIQUE,
    carrier_company_id  UUID         NOT NULL,
    plate               VARCHAR(16)  NOT NULL UNIQUE,
    type_code           VARCHAR(32)  NOT NULL REFERENCES vehicle_types (code),
    description         VARCHAR(64)  NOT NULL,
    depot_code          VARCHAR(16)  NOT NULL,
    status              VARCHAR(16)  NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE', 'ON_ROUTE', 'SERVICE')),
    service_until       DATE,
    odometer_km         INT          NOT NULL DEFAULT 0,
    last_lat            DOUBLE PRECISION,
    last_lng            DOUBLE PRECISION,
    last_speed_kmh      DOUBLE PRECISION,
    last_signal_at      TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE drivers (
    id                  UUID PRIMARY KEY,
    slug                VARCHAR(64)  NOT NULL UNIQUE,
    carrier_company_id  UUID         NOT NULL,
    user_id             UUID UNIQUE,
    name                VARCHAR(128) NOT NULL,
    phone               VARCHAR(32)  NOT NULL,
    email               VARCHAR(255) NOT NULL UNIQUE,
    depot_code          VARCHAR(16),
    status              VARCHAR(16)  NOT NULL DEFAULT 'INVITED' CHECK (status IN ('ACTIVE', 'INVITED')),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Seller warehouses as pickup points (projection of inventory WarehouseUpserted).
CREATE TABLE pickup_points (
    warehouse_id        UUID PRIMARY KEY,
    owner_company_id    UUID         NOT NULL,
    code                VARCHAR(16)  NOT NULL,
    company_name        VARCHAR(128) NOT NULL,
    address             VARCHAR(255) NOT NULL,
    lat                 DOUBLE PRECISION NOT NULL,
    lng                 DOUBLE PRECISION NOT NULL,
    window_from         TIME         NOT NULL DEFAULT '07:00',
    window_to           TIME         NOT NULL DEFAULT '16:00',
    service_time_min    INT          NOT NULL DEFAULT 15,
    dock_count          INT          NOT NULL DEFAULT 2,
    auto_ready          BOOLEAN      NOT NULL DEFAULT false,
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Packaging profiles (projection of inventory ProductLogisticsProfileChanged), JSON array of levels.
CREATE TABLE product_load_profiles (
    product_id          UUID PRIMARY KEY,
    seller_company_id   UUID,
    packaging           TEXT         NOT NULL,
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE planning_runs (
    id                  BIGINT PRIMARY KEY,
    carrier_company_id  UUID         NOT NULL,
    delivery_date       DATE         NOT NULL,
    status              VARCHAR(16)  NOT NULL CHECK (status IN ('QUEUED','MATRIX','SOLVING','PROPOSED','APPROVED','REJECTED','FAILED')),
    trigger_kind        VARCHAR(16)  NOT NULL CHECK (trigger_kind IN ('SCHEDULED', 'MANUAL')),
    matrix_source       VARCHAR(16)  NOT NULL DEFAULT 'FALLBACK',
    params              TEXT         NOT NULL,
    shipments_count     INT          NOT NULL DEFAULT 0,
    unassigned          TEXT         NOT NULL DEFAULT '[]',
    solo_cost           NUMERIC(12, 2) NOT NULL DEFAULT 0,
    plan_cost           NUMERIC(12, 2) NOT NULL DEFAULT 0,
    naive_km            DOUBLE PRECISION NOT NULL DEFAULT 0,
    plan_km             DOUBLE PRECISION NOT NULL DEFAULT 0,
    co2_kg              DOUBLE PRECISION NOT NULL DEFAULT 0,
    naive_co2_kg        DOUBLE PRECISION NOT NULL DEFAULT 0,
    progress            INT,
    solve_millis        BIGINT,
    error               TEXT,
    reject_reason       VARCHAR(64),
    reject_comment      TEXT,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    computed_at         TIMESTAMPTZ,
    decided_at          TIMESTAMPTZ,
    version             BIGINT       NOT NULL DEFAULT 0
);
CREATE SEQUENCE planning_run_seq START WITH 1188;
CREATE INDEX ix_planning_runs_date ON planning_runs (carrier_company_id, delivery_date);

CREATE TABLE trips (
    id                  UUID PRIMARY KEY,
    number              VARCHAR(16)  NOT NULL UNIQUE,
    carrier_company_id  UUID         NOT NULL,
    run_id              BIGINT REFERENCES planning_runs (id),
    trip_date           DATE         NOT NULL,
    route_slot          INT          NOT NULL DEFAULT 1,
    status              VARCHAR(16)  NOT NULL CHECK (status IN ('DRAFT','APPROVED','IN_PROGRESS','COMPLETED','CANCELLED')),
    vehicle_id          UUID REFERENCES vehicles (id),
    plate               VARCHAR(16)  NOT NULL,
    vehicle_type_code   VARCHAR(32)  NOT NULL REFERENCES vehicle_types (code),
    vehicle_description VARCHAR(64)  NOT NULL,
    driver_id           UUID REFERENCES drivers (id),
    driver_name         VARCHAR(128),
    depot_code          VARCHAR(16)  NOT NULL,
    planned_km          DOUBLE PRECISION NOT NULL DEFAULT 0,
    actual_km           DOUBLE PRECISION,
    planned_duration_min INT         NOT NULL DEFAULT 0,
    actual_duration_min INT,
    planned_cost        NUMERIC(12, 2) NOT NULL DEFAULT 0,
    actual_cost         NUMERIC(12, 2),
    peak_weight_kg      DOUBLE PRECISION NOT NULL DEFAULT 0,
    peak_ldm            DOUBLE PRECISION NOT NULL DEFAULT 0,
    planned_seal        VARCHAR(32),
    start_time          VARCHAR(5)   NOT NULL DEFAULT '06:00',
    start_odometer      INT,
    end_odometer        INT,
    started_at          TIMESTAMPTZ,
    finished_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX ix_trips_date ON trips (carrier_company_id, trip_date);
CREATE INDEX ix_trips_run ON trips (run_id);

CREATE TABLE trip_stops (
    id                  UUID PRIMARY KEY,
    trip_id             UUID         NOT NULL REFERENCES trips (id) ON DELETE CASCADE,
    seq                 INT          NOT NULL,
    kind                VARCHAR(8)   NOT NULL CHECK (kind IN ('PICKUP', 'DELIVERY')),
    company             VARCHAR(128) NOT NULL,
    place               VARCHAR(128),
    address             VARCHAR(255) NOT NULL DEFAULT '',
    warehouse_id        UUID,
    window_from         VARCHAR(5)   NOT NULL,
    window_to           VARCHAR(5)   NOT NULL,
    eta                 VARCHAR(5)   NOT NULL,
    pallets             INT          NOT NULL DEFAULT 0,
    weight_kg           DOUBLE PRECISION NOT NULL DEFAULT 0,
    for_date            VARCHAR(5),
    lat                 DOUBLE PRECISION NOT NULL,
    lng                 DOUBLE PRECISION NOT NULL,
    leg_km              DOUBLE PRECISION NOT NULL DEFAULT 0,
    leg_minutes         INT          NOT NULL DEFAULT 0,
    shipment_ids        TEXT         NOT NULL DEFAULT '[]',
    status              VARCHAR(16)  NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','PICKED_UP','DELIVERED','DELIVERY_FAILED','SKIPPED')),
    actual              VARCHAR(5),
    arrived_at          TIMESTAMPTZ,
    completed_at        TIMESTAMPTZ,
    contact_name        VARCHAR(128),
    contact_phone       VARCHAR(32),
    scanned             TEXT         NOT NULL DEFAULT '[]',
    foreign_scans       TEXT         NOT NULL DEFAULT '[]',
    seal_number         VARCHAR(32),
    seal_photos         INT,
    seal_recorded_at    TIMESTAMPTZ,
    seal_check          VARCHAR(8),
    partial_pickup      TEXT,
    failure             TEXT,
    damages             TEXT         NOT NULL DEFAULT '[]',
    pod                 TEXT,
    CONSTRAINT uq_trip_stops_seq UNIQUE (trip_id, seq) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE shipments (
    id                  UUID PRIMARY KEY,
    number              VARCHAR(24)  NOT NULL UNIQUE,
    kind                VARCHAR(8)   NOT NULL DEFAULT 'ORDER' CHECK (kind IN ('ORDER', 'TRANSFER')),
    order_id            UUID,
    order_number        VARCHAR(32),
    seller_company_id   UUID,
    buyer_company_id    UUID,
    carrier_company_id  UUID         NOT NULL,
    warehouse_id        UUID,
    sender_name         VARCHAR(128) NOT NULL,
    receiver_name       VARCHAR(128) NOT NULL,
    pickup_address      VARCHAR(255) NOT NULL DEFAULT '',
    pickup_lat          DOUBLE PRECISION NOT NULL,
    pickup_lng          DOUBLE PRECISION NOT NULL,
    dropoff_location_id UUID,
    dropoff_address     VARCHAR(255) NOT NULL DEFAULT '',
    dropoff_city        VARCHAR(64)  NOT NULL DEFAULT '',
    dropoff_lat         DOUBLE PRECISION NOT NULL,
    dropoff_lng         DOUBLE PRECISION NOT NULL,
    window_from         TIMESTAMPTZ  NOT NULL,
    window_to           TIMESTAMPTZ  NOT NULL,
    pool_date           DATE         NOT NULL,
    weight_kg           DOUBLE PRECISION NOT NULL DEFAULT 0,
    volume_m3           DOUBLE PRECISION NOT NULL DEFAULT 0,
    floor_units         INT          NOT NULL DEFAULT 0,
    ldm                 DOUBLE PRECISION NOT NULL DEFAULT 0,
    hu_count            INT          NOT NULL DEFAULT 0,
    max_hu_length_mm    INT          NOT NULL DEFAULT 0,
    max_hu_height_mm    INT          NOT NULL DEFAULT 0,
    lines               TEXT         NOT NULL DEFAULT '[]',
    status              VARCHAR(24)  NOT NULL CHECK (status IN ('AWAITING_READINESS','READY_FOR_PLANNING','PLANNED','PICKED_UP','DELIVERED','DELIVERY_FAILED','CANCELLED')),
    risk                VARCHAR(8)   NOT NULL DEFAULT 'LOW' CHECK (risk IN ('LOW', 'MEDIUM', 'HIGH')),
    risk_cause          VARCHAR(255),
    notified_at         TIMESTAMPTZ,
    carry_over          INT          NOT NULL DEFAULT 0,
    attempts            INT          NOT NULL DEFAULT 0,
    quote_id            UUID,
    delivery_price_net  NUMERIC(12, 2),
    solo_cost           NUMERIC(12, 2),
    allocated_cost      NUMERIC(12, 2),
    transfer_price      NUMERIC(12, 2),
    trip_id             UUID REFERENCES trips (id),
    planning_run_id     BIGINT REFERENCES planning_runs (id),
    pickup_eta          TIMESTAMPTZ,
    delivery_eta        TIMESTAMPTZ,
    picked_up_at        TIMESTAMPTZ,
    delivered_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0
);
-- CreateShipments natural key (docs/contracts/events/logistics-commands.md): orderId + warehouseId.
CREATE UNIQUE INDEX uq_shipments_order_warehouse ON shipments (order_id, warehouse_id) WHERE kind = 'ORDER';
CREATE INDEX ix_shipments_pool ON shipments (carrier_company_id, pool_date) WHERE status = 'READY_FOR_PLANNING';
CREATE INDEX ix_shipments_order ON shipments (order_id);
CREATE INDEX ix_shipments_trip ON shipments (trip_id);

CREATE TABLE shipment_handling_units (
    id                  UUID PRIMARY KEY,
    shipment_id         UUID         NOT NULL REFERENCES shipments (id) ON DELETE CASCADE,
    seq                 INT          NOT NULL,
    sscc                VARCHAR(20)  NOT NULL UNIQUE,
    kind                VARCHAR(16)  NOT NULL CHECK (kind IN ('EUR', 'IND', 'PARCELS')),
    length_mm           INT          NOT NULL,
    width_mm            INT          NOT NULL,
    height_mm           INT          NOT NULL,
    weight_kg           DOUBLE PRECISION NOT NULL,
    stackable           BOOLEAN      NOT NULL DEFAULT false,
    locked              BOOLEAN      NOT NULL DEFAULT false
);
CREATE INDEX ix_hu_shipment ON shipment_handling_units (shipment_id);

CREATE TABLE planning_params (
    carrier_company_id  UUID PRIMARY KEY,
    time_limit_s        INT          NOT NULL,
    depot               VARCHAR(64)  NOT NULL,
    vehicle_types       VARCHAR(64)  NOT NULL,
    include_backhauls   BOOLEAN      NOT NULL
);

CREATE TABLE dock_slots (
    id                  UUID PRIMARY KEY,
    carrier_company_id  UUID         NOT NULL,
    slot_date           DATE         NOT NULL,
    warehouse_id        UUID,
    warehouse_owner_id  UUID,
    warehouse_label     VARCHAR(160) NOT NULL,
    dock                VARCHAR(32)  NOT NULL,
    start_at            TIMESTAMPTZ  NOT NULL,
    end_at              TIMESTAMPTZ  NOT NULL,
    trip_id             UUID REFERENCES trips (id) ON DELETE CASCADE,
    stop_id             UUID,
    ref                 VARCHAR(32),
    status              VARCHAR(16)  NOT NULL CHECK (status IN ('PROPOSED','CONFIRMED','IN_LOADING','LOADED','SHORT_LOADED','CANCELLED')),
    infeasible          BOOLEAN      NOT NULL DEFAULT false,
    requested_start     TIMESTAMPTZ,
    requested_end       TIMESTAMPTZ,
    requested_reason    VARCHAR(255),
    seal_no             VARCHAR(32),
    short_reason        VARCHAR(255),
    scanned             TEXT         NOT NULL DEFAULT '[]',
    foreign_scans       TEXT         NOT NULL DEFAULT '[]',
    reminded_at         TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    version             BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX ix_dock_slots_date ON dock_slots (slot_date);

CREATE TABLE transport_documents (
    id                  UUID PRIMARY KEY,
    number              VARCHAR(40)  NOT NULL UNIQUE,
    kind                VARCHAR(16)  NOT NULL CHECK (kind IN ('CMR','LOAD_PLAN','WZ','PACKING_LIST','POD')),
    trip_id             UUID         NOT NULL REFERENCES trips (id) ON DELETE CASCADE,
    stop_seq            INT,
    stop_name           VARCHAR(160),
    shipment_id         UUID,
    status              VARCHAR(16)  NOT NULL CHECK (status IN ('ISSUED','SIGNED','DONE','APPROVED','DELIVERED')),
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_documents_trip ON transport_documents (trip_id);

-- Driver actions are replayed from an offline queue: the client action id dedupes them.
CREATE TABLE driver_actions (
    action_id           VARCHAR(64)  PRIMARY KEY,
    trip_id             UUID         NOT NULL,
    type                VARCHAR(32)  NOT NULL,
    result              TEXT,
    received_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE delivery_quotes (
    id                  UUID PRIMARY KEY,
    seller_company_id   UUID,
    vehicle_type_code   VARCHAR(32)  NOT NULL,
    depot_code          VARCHAR(16)  NOT NULL,
    km                  DOUBLE PRECISION NOT NULL,
    minutes             INT          NOT NULL,
    solo_cost           NUMERIC(12, 2) NOT NULL,
    price_net           NUMERIC(12, 2) NOT NULL,
    breakdown           TEXT         NOT NULL,
    valid_until         TIMESTAMPTZ  NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- GraphHopper matrix cache (vault 21 §3.4): cell = geohash-8, invalidated by graph version.
CREATE TABLE distance_cache (
    profile             VARCHAR(16)  NOT NULL,
    from_cell           VARCHAR(12)  NOT NULL,
    to_cell             VARCHAR(12)  NOT NULL,
    distance_m          DOUBLE PRECISION NOT NULL,
    duration_s          DOUBLE PRECISION NOT NULL,
    osm_version         VARCHAR(64)  NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    PRIMARY KEY (profile, from_cell, to_cell)
);

-- Human numbers (DST/yyyy/MM/nnnn, TR-nnnn, CMR/...).
CREATE TABLE number_sequences (
    seq_key             VARCHAR(64)  PRIMARY KEY,
    value               BIGINT       NOT NULL
);
