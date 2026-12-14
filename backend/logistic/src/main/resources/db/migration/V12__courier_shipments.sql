-- WS-7 external carriers (spec 2026-12-14-ws7-carriers-design.md §5): courier shipments of a seller, their timeline, the
-- per-label charge record and the state of the Fake carrier. Courier shipments are a separate aggregate: they never
-- enter the `shipments` pool, so planning (VRP, consolidation) cannot see them. Additive; nothing existing is altered.

CREATE TABLE courier_shipments
(
    id                   UUID PRIMARY KEY,
    number               VARCHAR(32)   NOT NULL UNIQUE,
    seller_company_id    UUID          NOT NULL,
    buyer_company_id     UUID,
    source_type          VARCHAR(16)   NOT NULL CHECK (source_type IN ('ORDER', 'SALES_ORDER', 'MANUAL')),
    source_id            UUID,
    source_number        VARCHAR(64),
    order_id             UUID,
    shipment_id          UUID,
    provider             VARCHAR(16)   NOT NULL CHECK (provider IN ('FAKE', 'INPOST')),
    service              VARCHAR(16)   NOT NULL CHECK (service IN ('LOCKER', 'COURIER')),
    parcel_size          VARCHAR(1)    NOT NULL CHECK (parcel_size IN ('A', 'B', 'C')),
    weight_kg            NUMERIC(5, 2) NOT NULL CHECK (weight_kg > 0 AND weight_kg <= 25),
    receiver_company     VARCHAR(100),
    receiver_first_name  VARCHAR(60)   NOT NULL,
    receiver_last_name   VARCHAR(60)   NOT NULL,
    receiver_email       VARCHAR(120)  NOT NULL,
    receiver_phone       VARCHAR(9)    NOT NULL,
    locker_code          VARCHAR(16),
    address_street       VARCHAR(120),
    address_building     VARCHAR(20),
    address_city         VARCHAR(80),
    address_post_code    VARCHAR(6),
    reference            VARCHAR(100),
    comments             VARCHAR(200),
    status               VARCHAR(20)   NOT NULL
        CHECK (status IN ('CREATED', 'LABEL_READY', 'IN_TRANSIT', 'OUT_FOR_DELIVERY', 'READY_FOR_PICKUP', 'DELIVERED',
                          'RETURNED', 'CANCELLED', 'FAILED')),
    provider_status      VARCHAR(64),
    provider_shipment_id VARCHAR(64),
    tracking_number      VARCHAR(64),
    error_code           VARCHAR(40),
    poll_attempts        INT           NOT NULL DEFAULT 0,
    next_poll_at         TIMESTAMPTZ,
    label_issued_at      TIMESTAMPTZ,
    delivered_at         TIMESTAMPTZ,
    created_by           VARCHAR(120),
    created_at           TIMESTAMPTZ   NOT NULL,
    updated_at           TIMESTAMPTZ   NOT NULL,
    version              BIGINT        NOT NULL DEFAULT 0
);
CREATE INDEX ix_courier_shipments_seller ON courier_shipments (seller_company_id, created_at DESC);
CREATE INDEX ix_courier_shipments_buyer ON courier_shipments (buyer_company_id, order_id) WHERE buyer_company_id IS NOT NULL;
CREATE INDEX ix_courier_shipments_poll ON courier_shipments (next_poll_at) WHERE next_poll_at IS NOT NULL;
CREATE INDEX ix_courier_shipments_source ON courier_shipments (seller_company_id, source_type, source_id);
-- at most one live courier shipment per pool shipment
CREATE UNIQUE INDEX uq_courier_shipments_live_shipment ON courier_shipments (shipment_id)
    WHERE shipment_id IS NOT NULL AND status NOT IN ('CANCELLED', 'FAILED', 'RETURNED');

CREATE TABLE courier_events
(
    id                   BIGSERIAL PRIMARY KEY,
    courier_shipment_id  UUID         NOT NULL REFERENCES courier_shipments (id) ON DELETE CASCADE,
    at                   TIMESTAMPTZ  NOT NULL,
    status               VARCHAR(20)  NOT NULL,
    provider_status      VARCHAR(64),
    note                 VARCHAR(200)
);
CREATE INDEX ix_courier_events_shipment ON courier_events (courier_shipment_id, id);

-- one row per label: the first successful label download of a shipment is the billable one (re-downloads are free)
CREATE TABLE courier_label_charges
(
    id                  UUID PRIMARY KEY,
    courier_shipment_id UUID          NOT NULL UNIQUE REFERENCES courier_shipments (id),
    seller_company_id   UUID          NOT NULL,
    amount              NUMERIC(10, 2) NOT NULL CHECK (amount >= 0),
    currency            VARCHAR(3)    NOT NULL DEFAULT 'PLN',
    format              VARCHAR(8)    NOT NULL,
    issued_at           TIMESTAMPTZ   NOT NULL
);
CREATE INDEX ix_courier_label_charges_seller ON courier_label_charges (seller_company_id, issued_at);

-- the Fake carrier keeps its parcels here so a restart does not lose them
CREATE TABLE fake_carrier_parcels
(
    provider_id     VARCHAR(64) PRIMARY KEY,
    raw_status      VARCHAR(64) NOT NULL,
    tracking_number VARCHAR(64),
    created_at      TIMESTAMPTZ NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL
);
