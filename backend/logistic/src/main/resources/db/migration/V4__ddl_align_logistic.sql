-- BL-15 / F-23: align logistic schema with vault note 07 §1, §5, §10a (see docs/contracts/ddl-reconciliation.md).
-- Forward-only; every constraint was checked against the local demo data first.

-- §5 / §10a.1: indexes on FK columns and access paths (PostgreSQL does not create them).
CREATE INDEX IF NOT EXISTS ix_vehicles_type ON vehicles (type_code);
CREATE INDEX IF NOT EXISTS ix_trips_vehicle_date ON trips (vehicle_id, trip_date);        -- note 07: ix_route_sheets_vehicle_date
CREATE INDEX IF NOT EXISTS ix_trips_driver ON trips (driver_id) WHERE driver_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_trips_vehicle_type ON trips (vehicle_type_code);
CREATE INDEX IF NOT EXISTS ix_shipments_run ON shipments (planning_run_id) WHERE planning_run_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_dock_slots_trip ON dock_slots (trip_id) WHERE trip_id IS NOT NULL;

-- §5 invariants: chk_window, chk_load (load columns of the code model: kg, m³, floor units, LDM, HU count).
ALTER TABLE shipments ADD CONSTRAINT chk_shipments_window CHECK (window_to > window_from);
ALTER TABLE shipments ADD CONSTRAINT chk_shipments_load CHECK (
    weight_kg >= 0 AND volume_m3 >= 0 AND floor_units >= 0 AND ldm >= 0 AND hu_count >= 0);

-- §1 money: NUMERIC(15,2) (precision widening only, scale unchanged).
ALTER TABLE delivery_quotes ALTER COLUMN price_net TYPE NUMERIC(15, 2);
ALTER TABLE delivery_quotes ALTER COLUMN solo_cost TYPE NUMERIC(15, 2);
ALTER TABLE planning_runs ALTER COLUMN solo_cost TYPE NUMERIC(15, 2);
ALTER TABLE planning_runs ALTER COLUMN plan_cost TYPE NUMERIC(15, 2);
ALTER TABLE shipments ALTER COLUMN delivery_price_net TYPE NUMERIC(15, 2);
ALTER TABLE shipments ALTER COLUMN solo_cost TYPE NUMERIC(15, 2);
ALTER TABLE shipments ALTER COLUMN allocated_cost TYPE NUMERIC(15, 2);
ALTER TABLE shipments ALTER COLUMN transfer_price TYPE NUMERIC(15, 2);
ALTER TABLE trips ALTER COLUMN planned_cost TYPE NUMERIC(15, 2);
ALTER TABLE trips ALTER COLUMN actual_cost TYPE NUMERIC(15, 2);
