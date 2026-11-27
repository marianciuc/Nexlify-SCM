-- Vault note 33 §3 (key decision, line 125): the logistics profile (packaging) belongs to the MASTER product, not to
-- the seller's offer — dimensions and weight of a physical product do not depend on the seller.
-- Levels UNIT / CARTON / PALLET (1..3 per master product, note 33 class ProductPackaging).
--
-- Data migration: the packaging that used to live on `offers` (units_per_carton, cartons_per_pallet,
-- gross_weight_kg, dimensions_mm) is copied to the master product. When several offers of one master product
-- disagree, the most complete profile wins (non-default values first, ACTIVE offers first, most recently updated).
-- The offer columns stay as a read-only MIRROR of the master packaging (kept in sync by MasterPackagingService;
-- the V9xx dev seeds and the rebalance pallet rounding still read them) and are dropped with the legacy facades
-- (WP-26). The pre-migration per-offer values are kept in `offer_packaging_v10_backup` (reversible).
-- On a fresh `local` database this runs before the V9xx seeds; V910__seed_product_packaging repeats the backfill.

CREATE TABLE product_packaging (
    id                 UUID          PRIMARY KEY,
    master_product_id  UUID          NOT NULL REFERENCES master_products (id),
    level              VARCHAR(8)    NOT NULL,
    units_per_level    INT           NOT NULL DEFAULT 1,
    dimensions_mm      VARCHAR(64)   NOT NULL DEFAULT '',
    gross_weight_kg    NUMERIC(12,3) NOT NULL DEFAULT 0,
    stackable          BOOLEAN       NOT NULL DEFAULT TRUE,
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_by         VARCHAR(128),
    CONSTRAINT ck_product_packaging_level CHECK (level IN ('UNIT','CARTON','PALLET')),
    CONSTRAINT ck_product_packaging_units CHECK (units_per_level >= 1),
    CONSTRAINT ck_product_packaging_weight CHECK (gross_weight_kg >= 0),
    CONSTRAINT uq_product_packaging_level UNIQUE (master_product_id, level)
);

CREATE TABLE offer_packaging_v10_backup AS
SELECT id AS offer_id, master_product_id, units_per_carton, cartons_per_pallet, gross_weight_kg, dimensions_mm,
       now() AS backed_up_at
FROM offers;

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
       l.level = 'CARTON', 'V10'
FROM src s CROSS JOIN (VALUES ('CARTON'), ('PALLET')) AS l(level)
ON CONFLICT (master_product_id, level) DO NOTHING;

INSERT INTO product_packaging (id, master_product_id, level, units_per_level, gross_weight_kg, updated_by)
SELECT gen_random_uuid(), m.id, 'UNIT', 1, m.weight_kg, 'V10'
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
