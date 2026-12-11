-- WS-6 partner fleet (spec 2026-12-08 §5.4, §6.1): uniqueness per carrier, partner statuses, direct-delivery columns,
-- company_entitlements projection, self-delivery settings, fleet audit. Existing rows all belong to the platform carrier.
--
-- Constraint names observed on a Testcontainers Postgres 16 migrated to V8 (select conrelid::regclass, contype, conname
-- from pg_constraint where connamespace = 'logistic'::regnamespace, tables vehicles/drivers/trips/shipments/
-- transport_documents). They match the spec §6.1 names, nothing had to be corrected:
--   drivers               c drivers_status_check            u drivers_email_key   u drivers_slug_key   u drivers_user_id_key
--   shipments             c chk_shipments_load, chk_shipments_window, shipments_kind_check, shipments_risk_check,
--                           shipments_status_check          u shipments_number_key
--   transport_documents   c transport_documents_kind_check, transport_documents_status_check
--                         u transport_documents_number_key
--   trips                 c trips_break_minutes_check, trips_crew_extra_cost_check, trips_crew_mode_check,
--                           trips_driving_minutes_check, trips_rest_minutes_check, trips_status_check
--                         u trips_number_key
--   vehicles              c vehicles_status_check           u vehicles_plate_key  u vehicles_slug_key
-- (the unique constraints own a same-named index; dropping the constraint drops the index).

ALTER TABLE vehicles DROP CONSTRAINT IF EXISTS vehicles_plate_key, DROP CONSTRAINT IF EXISTS vehicles_slug_key;
ALTER TABLE vehicles ADD CONSTRAINT uq_vehicles_carrier_plate UNIQUE (carrier_company_id, plate),
                     ADD CONSTRAINT uq_vehicles_carrier_slug UNIQUE (carrier_company_id, slug);
ALTER TABLE vehicles DROP CONSTRAINT IF EXISTS vehicles_status_check;
ALTER TABLE vehicles ADD CONSTRAINT vehicles_status_check CHECK (status IN ('AVAILABLE', 'ON_ROUTE', 'SERVICE', 'RETIRED')),
                     ADD COLUMN retired_at TIMESTAMPTZ;

ALTER TABLE drivers DROP CONSTRAINT IF EXISTS drivers_slug_key, DROP CONSTRAINT IF EXISTS drivers_email_key;
ALTER TABLE drivers ADD CONSTRAINT uq_drivers_carrier_slug UNIQUE (carrier_company_id, slug);
-- e-mails are compared case-insensitively from now on; normalise stored ones so the index cannot fail on old data
UPDATE drivers SET email = lower(email) WHERE email <> lower(email);
CREATE UNIQUE INDEX uq_drivers_carrier_email ON drivers (carrier_company_id, lower(email));
ALTER TABLE drivers DROP CONSTRAINT IF EXISTS drivers_status_check;
ALTER TABLE drivers ADD CONSTRAINT drivers_status_check CHECK (status IN ('ACTIVE', 'INVITED', 'INACTIVE')),
                    ADD COLUMN source VARCHAR(12) NOT NULL DEFAULT 'INVITATION' CHECK (source IN ('INVITATION', 'ACCOUNT')),
                    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now();

ALTER TABLE trips DROP CONSTRAINT IF EXISTS trips_number_key;
ALTER TABLE trips ADD CONSTRAINT uq_trips_carrier_number UNIQUE (carrier_company_id, number);

ALTER TABLE shipments DROP CONSTRAINT IF EXISTS shipments_number_key, DROP CONSTRAINT IF EXISTS shipments_kind_check;
ALTER TABLE shipments ADD CONSTRAINT uq_shipments_carrier_number UNIQUE (carrier_company_id, number),
                      ADD CONSTRAINT shipments_kind_check CHECK (kind IN ('ORDER', 'TRANSFER', 'DIRECT')),
                      ADD COLUMN sales_order_id UUID,
                      ADD COLUMN sales_order_number VARCHAR(32);
CREATE UNIQUE INDEX uq_shipments_sales_order ON shipments (sales_order_id) WHERE kind = 'DIRECT';

ALTER TABLE transport_documents ADD COLUMN carrier_company_id UUID;
UPDATE transport_documents d SET carrier_company_id = t.carrier_company_id FROM trips t WHERE t.id = d.trip_id;
ALTER TABLE transport_documents ALTER COLUMN carrier_company_id SET NOT NULL,
                                DROP CONSTRAINT IF EXISTS transport_documents_number_key,
                                ADD CONSTRAINT uq_documents_carrier_number UNIQUE (carrier_company_id, number);

ALTER TABLE delivery_quotes ADD COLUMN carrier_company_id UUID,
                            ADD COLUMN delivery_mode VARCHAR(8) NOT NULL DEFAULT 'PLATFORM'
                                CHECK (delivery_mode IN ('PLATFORM', 'SELLER'));

ALTER TABLE planning_runs ADD COLUMN requested_by_id UUID,
                          ADD COLUMN requested_by_email VARCHAR(255),
                          ADD COLUMN decided_by_email VARCHAR(255);

-- Local projection of CompanyEntitlementsChanged (copy of inventory V12 company_entitlements, §5.8). A company without
-- a row has no TRANSPORT module; the projection code comes with the carrier-scope task.
CREATE TABLE company_entitlements
(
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

CREATE TABLE self_delivery_settings
(                                              -- §5.12
    carrier_company_id UUID PRIMARY KEY,
    enabled            BOOLEAN        NOT NULL DEFAULT false,
    depot_code         VARCHAR(16)    NOT NULL,
    radius_km          INT            NOT NULL DEFAULT 50 CHECK (radius_km BETWEEN 5 AND 300),
    base_price_net     NUMERIC(12, 2) NOT NULL CHECK (base_price_net >= 0),
    price_per_km_net   NUMERIC(8, 2)  NOT NULL CHECK (price_per_km_net >= 0),
    lead_days          INT            NOT NULL DEFAULT 1 CHECK (lead_days BETWEEN 0 AND 14),
    updated_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_by         VARCHAR(255),
    version            BIGINT         NOT NULL DEFAULT 0
);

CREATE TABLE fleet_audit
(                                              -- §5.16, append-only
    id                 UUID PRIMARY KEY,
    carrier_company_id UUID         NOT NULL,
    at                 TIMESTAMPTZ  NOT NULL,
    actor_id           UUID,
    actor_email        VARCHAR(255) NOT NULL,
    action             VARCHAR(32)  NOT NULL,
    entity_type        VARCHAR(16)  NOT NULL,
    entity_id          VARCHAR(64),
    entity_label       VARCHAR(128),
    -- JSON, not JSONB: the history lists the changed fields in the order of the DTO (JSONB re-sorts keys); nothing queries inside.
    before             JSON,
    after              JSON
);
CREATE INDEX ix_fleet_audit_carrier_at ON fleet_audit (carrier_company_id, at DESC);
CREATE INDEX ix_fleet_audit_entity ON fleet_audit (carrier_company_id, entity_type, entity_id);
