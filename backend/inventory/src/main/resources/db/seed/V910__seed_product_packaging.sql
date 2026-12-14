-- Dev seed (profile `local`): on a fresh database V10__master_product_packaging runs before the V9xx seeds, so the
-- seeded offers' packaging is moved to their master products here. Idempotent (ON CONFLICT DO NOTHING; the offer
-- mirror update is a no-op when already in sync) — on an already seeded database V10 did the work.

WITH src AS (
    SELECT DISTINCT ON (o.master_product_id)
           o.master_product_id, GREATEST(o.units_per_carton, 1) AS per_carton,
           GREATEST(o.cartons_per_pallet, 1) AS per_pallet, o.gross_weight_kg, o.dimensions_mm
    FROM offers o
    ORDER BY o.master_product_id,
             (o.gross_weight_kg > 0 OR o.units_per_carton > 1 OR o.cartons_per_pallet > 1 OR o.dimensions_mm <> '') DESC,
             (o.status = 'ACTIVE') DESC, o.updated_at DESC, o.id
)
INSERT INTO product_packaging (id, master_product_id, level, units_per_level, dimensions_mm, gross_weight_kg, stackable, updated_by)
SELECT gen_random_uuid(), s.master_product_id, l.level,
       CASE l.level WHEN 'CARTON' THEN s.per_carton ELSE s.per_pallet END,
       CASE l.level WHEN 'CARTON' THEN s.dimensions_mm ELSE '' END,
       CASE l.level WHEN 'CARTON' THEN s.gross_weight_kg ELSE s.gross_weight_kg * s.per_pallet END,
       l.level = 'CARTON', 'V910'
FROM src s CROSS JOIN (VALUES ('CARTON'), ('PALLET')) AS l(level)
ON CONFLICT (master_product_id, level) DO NOTHING;

INSERT INTO product_packaging (id, master_product_id, level, units_per_level, gross_weight_kg, updated_by)
SELECT gen_random_uuid(), m.id, 'UNIT', 1, m.weight_kg, 'V910'
FROM master_products m
WHERE EXISTS (SELECT 1 FROM product_packaging p WHERE p.master_product_id = m.id)
ON CONFLICT (master_product_id, level) DO NOTHING;

-- offers mirror the master packaging from now on
UPDATE offers o
SET units_per_carton = c.units_per_level, dimensions_mm = c.dimensions_mm, gross_weight_kg = c.gross_weight_kg,
    cartons_per_pallet = p.units_per_level
FROM product_packaging c, product_packaging p
WHERE c.master_product_id = o.master_product_id AND c.level = 'CARTON'
  AND p.master_product_id = o.master_product_id AND p.level = 'PALLET';
