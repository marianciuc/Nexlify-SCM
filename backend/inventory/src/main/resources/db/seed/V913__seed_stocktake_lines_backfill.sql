-- Seeds run after V19 on a fresh database: the seeded stocktake lines were inserted without the product and location
-- that V19 added (V19 backfilled only the rows that existed when it ran). Idempotent; a no-op on the stand.
UPDATE stocktake_lines l
SET product_id = b.offer_id, location_id = b.location_id
FROM batches b
WHERE b.id = l.batch_id AND (l.product_id IS NULL OR l.location_id IS NULL);
