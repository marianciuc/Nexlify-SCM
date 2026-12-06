-- inventory: warehouse zones and locations as entities (WS-1, BIN_LOCATIONS). A batch lives in a location; a location
-- belongs to a zone of its warehouse. The old free-text columns batches.location and warehouses.zones stay physically
-- present but dead: the local seeds (applied on the stand, loaded after V14 on a fresh database) still write them, so
-- BEFORE/AFTER INSERT triggers translate that text into zones/locations. Application code never reads or writes them.

-- (1) tables
CREATE TABLE warehouse_zones (
    id            UUID         PRIMARY KEY,
    warehouse_id  UUID         NOT NULL REFERENCES warehouses (id),
    code          VARCHAR(32)  NOT NULL,
    name          VARCHAR(128) NOT NULL,
    kind          VARCHAR(16)  NOT NULL,
    CONSTRAINT uq_warehouse_zones_code UNIQUE (warehouse_id, code),
    CONSTRAINT ck_warehouse_zones_kind CHECK (kind IN ('STORAGE', 'RECEIVING', 'SHIPPING', 'QUARANTINE'))
);

CREATE TABLE warehouse_locations (
    id            UUID         PRIMARY KEY,
    warehouse_id  UUID         NOT NULL REFERENCES warehouses (id),
    zone_id       UUID         NOT NULL REFERENCES warehouse_zones (id),
    code          VARCHAR(64)  NOT NULL,
    active        BOOLEAN      NOT NULL DEFAULT TRUE,
    is_default    BOOLEAN      NOT NULL DEFAULT FALSE,
    CONSTRAINT uq_warehouse_locations_code UNIQUE (warehouse_id, code)
);
CREATE UNIQUE INDEX uq_warehouse_locations_default ON warehouse_locations (warehouse_id) WHERE is_default;
CREATE INDEX ix_warehouse_locations_zone ON warehouse_locations (zone_id);

-- a receipt line may name the location the goods are put away to
ALTER TABLE stock_document_lines ADD COLUMN location_code VARCHAR(64);

-- the batch card gets a relocation line (quantity 0)
ALTER TABLE batch_movements DROP CONSTRAINT ck_batch_movements_type;
ALTER TABLE batch_movements ADD CONSTRAINT ck_batch_movements_type
    CHECK (document_type IN ('PZ', 'PZK', 'WZ', 'MM', 'RW', 'PW', 'INW', 'RELOCATE'));

-- (2) find-or-create helpers (also called by the application for receipts into a new location code)
CREATE FUNCTION wh_zone_id(p_wh UUID, p_code TEXT, p_name TEXT, p_kind TEXT) RETURNS UUID AS $$
DECLARE
    z UUID;
BEGIN
    SELECT id INTO z FROM warehouse_zones WHERE warehouse_id = p_wh AND code = p_code;
    IF z IS NULL THEN
        INSERT INTO warehouse_zones (id, warehouse_id, code, name, kind)
        VALUES (gen_random_uuid(), p_wh, p_code, left(p_name, 128), p_kind)
        ON CONFLICT (warehouse_id, code) DO NOTHING;
        SELECT id INTO z FROM warehouse_zones WHERE warehouse_id = p_wh AND code = p_code;
    END IF;
    RETURN z;
END
$$ LANGUAGE plpgsql;

-- the warehouse's default location (receiving zone PRZYJĘCIA); created when missing
CREATE FUNCTION wh_default_location(p_wh UUID) RETURNS UUID AS $$
DECLARE
    l UUID;
    z UUID;
BEGIN
    SELECT id INTO l FROM warehouse_locations WHERE warehouse_id = p_wh AND is_default;
    IF l IS NULL THEN
        z := wh_zone_id(p_wh, 'PRZYJĘCIA', 'Przyjęcia', 'RECEIVING');
        INSERT INTO warehouse_locations (id, warehouse_id, zone_id, code, active, is_default)
        VALUES (gen_random_uuid(), p_wh, z, 'PRZYJĘCIA', TRUE, TRUE)
        ON CONFLICT DO NOTHING;
        SELECT id INTO l FROM warehouse_locations WHERE warehouse_id = p_wh AND is_default;
    END IF;
    RETURN l;
END
$$ LANGUAGE plpgsql;

-- location by code; unknown codes are created in the zone named by the prefix before the first dash; blank -> default
CREATE FUNCTION wh_location_for(p_wh UUID, p_code TEXT) RETURNS UUID AS $$
DECLARE
    c TEXT := btrim(COALESCE(p_code, ''));
    l UUID;
    z UUID;
    prefix TEXT;
BEGIN
    IF c = '' THEN
        RETURN wh_default_location(p_wh);
    END IF;
    SELECT id INTO l FROM warehouse_locations WHERE warehouse_id = p_wh AND code = c;
    IF l IS NULL THEN
        prefix := COALESCE(NULLIF(split_part(c, '-', 1), ''), c);
        z := wh_zone_id(p_wh, left(prefix, 32), prefix, 'STORAGE');
        INSERT INTO warehouse_locations (id, warehouse_id, zone_id, code, active, is_default)
        VALUES (gen_random_uuid(), p_wh, z, c, TRUE, FALSE)
        ON CONFLICT (warehouse_id, code) DO NOTHING;
        SELECT id INTO l FROM warehouse_locations WHERE warehouse_id = p_wh AND code = c;
    END IF;
    RETURN l;
END
$$ LANGUAGE plpgsql;

-- default zone and location of a warehouse plus one STORAGE zone per entry of the legacy comma-separated text
CREATE FUNCTION wh_init_locations(p_wh UUID, p_zones TEXT) RETURNS VOID AS $$
DECLARE
    entry TEXT;
BEGIN
    PERFORM wh_default_location(p_wh);
    FOR entry IN SELECT btrim(e) FROM unnest(string_to_array(COALESCE(p_zones, ''), ',')) AS e LOOP
        IF entry <> '' THEN
            PERFORM wh_zone_id(p_wh, left(entry, 32), entry, 'STORAGE');
        END IF;
    END LOOP;
END
$$ LANGUAGE plpgsql;

-- (3) batches point at locations
ALTER TABLE batches ADD COLUMN location_id UUID REFERENCES warehouse_locations (id);

-- (4) backfill the existing warehouses and batches
DO $$
DECLARE
    w RECORD;
BEGIN
    FOR w IN SELECT id, zones FROM warehouses LOOP
        PERFORM wh_init_locations(w.id, w.zones);
    END LOOP;
END $$;

UPDATE batches SET location_id = wh_location_for(warehouse_id, location);

ALTER TABLE batches ALTER COLUMN location_id SET NOT NULL;
CREATE INDEX ix_batches_location ON batches (location_id);

-- (5) triggers for every later insert path (seeds, legacy writers). The NOT NULL check runs after BEFORE triggers.
CREATE FUNCTION warehouses_init_locations() RETURNS TRIGGER AS $$
BEGIN
    PERFORM wh_init_locations(NEW.id, NEW.zones);
    RETURN NEW;
END
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_warehouses_init_locations
    AFTER INSERT ON warehouses
    FOR EACH ROW EXECUTE FUNCTION warehouses_init_locations();

CREATE FUNCTION batches_fill_location() RETURNS TRIGGER AS $$
BEGIN
    IF NEW.location_id IS NULL THEN
        NEW.location_id := wh_location_for(NEW.warehouse_id, NEW.location);
    END IF;
    RETURN NEW;
END
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_batches_fill_location
    BEFORE INSERT ON batches
    FOR EACH ROW EXECUTE FUNCTION batches_fill_location();
