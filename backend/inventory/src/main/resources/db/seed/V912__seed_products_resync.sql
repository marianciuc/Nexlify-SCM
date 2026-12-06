-- Demo products are created by the offers trigger (V13) at offer insert time; later seeds (V908 canonical GTINs,
-- V910 packaging) change master_products / offers afterwards. Bring the offer-backed products in line.
-- Idempotent: rows that already match are not touched. Products without an offer are left alone.
UPDATE products p
SET gtin = m.gtin,
    name = m.name,
    brand = m.brand,
    category_id = m.category_id,
    weight_kg = o.weight_kg,
    gross_weight_kg = o.gross_weight_kg,
    dimensions_mm = o.dimensions_mm,
    updated_at = now()
FROM offers o
JOIN master_products m ON m.id = o.master_product_id
WHERE p.id = o.id
  AND (p.gtin IS DISTINCT FROM m.gtin OR p.name IS DISTINCT FROM m.name OR p.brand IS DISTINCT FROM m.brand
       OR p.category_id IS DISTINCT FROM m.category_id OR p.weight_kg IS DISTINCT FROM o.weight_kg
       OR p.gross_weight_kg IS DISTINCT FROM o.gross_weight_kg OR p.dimensions_mm IS DISTINCT FROM o.dimensions_mm);
