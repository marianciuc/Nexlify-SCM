-- Drop-off coordinates captured at checkout (from users locations.geo) for logistics CreateShipments.
ALTER TABLE orders ADD COLUMN IF NOT EXISTS location_lat DOUBLE PRECISION;
ALTER TABLE orders ADD COLUMN IF NOT EXISTS location_lon DOUBLE PRECISION;
