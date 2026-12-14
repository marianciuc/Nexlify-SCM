-- Dev-only follow-up of V914 (V914 is applied on the stand and immutable). The demo sales order was in the first
-- warehouse by code (POZ1), where its goods have no stock, and every price was below the batch cost. Now: warehouse SZC1,
-- products FS-23-500 (tiered, 60 pcs) and RN-M-100 (10 pcs), both with plenty of free stock there, prices above cost
-- (base >= tier 1 >= tier 2 > unit cost; the individual price likewise) and the purchase prices just below the batch cost.
-- Idempotent and tolerant: every statement matches nothing when SZC1 / the products / the V914 rows are missing, and the
-- orders are touched only while still untouched (CONFIRMED / SENT, nothing issued or received, no linked document).

CREATE TEMP TABLE v915_ctx ON COMMIT DROP AS
SELECT w.id AS wh, p1.id AS p1, p1.base_unit AS u1, p1.vat_rate AS v1, p2.id AS p2, p2.base_unit AS u2, p2.vat_rate AS v2
FROM warehouses w, products p1, products p2
WHERE w.owner_company_id = '00000000-0000-0000-0000-000000000020' AND w.code = 'SZC1'
  AND p1.company_id = w.owner_company_id AND p1.sku = 'FS-23-500' AND p1.status = 'ACTIVE'
  AND p2.company_id = w.owner_company_id AND p2.sku = 'RN-M-100' AND p2.status = 'ACTIVE';

-- base sale prices, only where none is set
UPDATE products p SET sale_price_net = v.price
FROM v915_ctx c, (VALUES (1, 22.0000), (2, 26.0000)) AS v(n, price)
WHERE p.id = CASE v.n WHEN 1 THEN c.p1 ELSE c.p2 END AND p.sale_price_net IS NULL;

-- price list tiers and the individual price move to product 1 and are lifted above cost (13.9189)
UPDATE trade_price_list_items i SET product_id = c.p1, net_price = v.price
FROM v915_ctx c, (VALUES ('91400000-0000-0000-0000-000000000011'::uuid, 21.0000),
                         ('91400000-0000-0000-0000-000000000012'::uuid, 19.0000)) AS v(id, price)
WHERE i.id = v.id;
UPDATE counterparty_prices cp SET product_id = c.p1, net_price = 20.0000
FROM v915_ctx c WHERE cp.id = '91400000-0000-0000-0000-000000000020';

-- the sales order, while it is still the untouched demo order
CREATE TEMP TABLE v915_so ON COMMIT DROP AS
SELECT o.id FROM sales_orders o
WHERE o.id = '91400000-0000-0000-0000-000000000030' AND o.status = 'CONFIRMED'
  AND NOT EXISTS (SELECT 1 FROM sales_order_lines l WHERE l.order_id = o.id AND l.issued_base <> 0)
  AND NOT EXISTS (SELECT 1 FROM stock_documents d WHERE d.sales_order_id = o.id);

-- line 1: tier 50+ of the price list, 19.00 x 0.95 = 18.0500 (PRICE_LIST); line 2: base 26.00 x 0.95 = 24.7000 (BASE)
UPDATE sales_order_lines l SET product_id = x.product_id, unit_code = x.unit, quantity = x.qty, base_quantity = x.qty,
    net_price = x.price, discount_pct = 0, price_source = x.source, vat_rate = x.vat,
    line_net = round(x.price * x.qty, 2),
    line_vat = CASE WHEN x.vat ~ '^[0-9]+$' THEN round(round(x.price * x.qty, 2) * x.vat::numeric / 100, 2) ELSE 0 END,
    line_gross = round(x.price * x.qty, 2)
        + CASE WHEN x.vat ~ '^[0-9]+$' THEN round(round(x.price * x.qty, 2) * x.vat::numeric / 100, 2) ELSE 0 END
FROM (SELECT '91400000-0000-0000-0000-000000000031'::uuid AS id, c.p1 AS product_id, c.u1 AS unit, c.v1 AS vat,
             60 AS qty, 18.0500 AS price, 'PRICE_LIST' AS source FROM v915_ctx c
      UNION ALL
      SELECT '91400000-0000-0000-0000-000000000032'::uuid, c.p2, c.u2, c.v2, 10, 24.7000, 'BASE' FROM v915_ctx c) x
WHERE l.id = x.id AND l.order_id IN (SELECT id FROM v915_so);

UPDATE sales_orders o SET warehouse_id = c.wh,
    total_net = (SELECT sum(line_net) FROM sales_order_lines WHERE order_id = o.id),
    total_vat = (SELECT sum(line_vat) FROM sales_order_lines WHERE order_id = o.id),
    total_gross = (SELECT sum(line_gross) FROM sales_order_lines WHERE order_id = o.id)
FROM v915_ctx c WHERE o.id IN (SELECT id FROM v915_so);

-- the purchase order, while it is still the untouched demo order: SZC1, prices just below the batch cost
CREATE TEMP TABLE v915_po ON COMMIT DROP AS
SELECT o.id FROM purchase_orders o
WHERE o.id = '91400000-0000-0000-0000-000000000040' AND o.status = 'SENT'
  AND NOT EXISTS (SELECT 1 FROM purchase_order_lines l WHERE l.order_id = o.id AND l.received_base <> 0)
  AND NOT EXISTS (SELECT 1 FROM stock_documents d WHERE d.purchase_order_id = o.id);

UPDATE purchase_order_lines l SET product_id = x.product_id, unit_code = x.unit, quantity = x.qty, base_quantity = x.qty,
    net_price = x.price, vat_rate = x.vat,
    line_net = round(x.price * x.qty, 2),
    line_vat = CASE WHEN x.vat ~ '^[0-9]+$' THEN round(round(x.price * x.qty, 2) * x.vat::numeric / 100, 2) ELSE 0 END,
    line_gross = round(x.price * x.qty, 2)
        + CASE WHEN x.vat ~ '^[0-9]+$' THEN round(round(x.price * x.qty, 2) * x.vat::numeric / 100, 2) ELSE 0 END
FROM (SELECT '91400000-0000-0000-0000-000000000041'::uuid AS id, c.p1 AS product_id, c.u1 AS unit, c.v1 AS vat,
             200 AS qty, 13.5000 AS price FROM v915_ctx c
      UNION ALL
      SELECT '91400000-0000-0000-0000-000000000042'::uuid, c.p2, c.u2, c.v2, 100, 15.0000 FROM v915_ctx c) x
WHERE l.id = x.id AND l.order_id IN (SELECT id FROM v915_po);

UPDATE purchase_orders o SET warehouse_id = c.wh,
    total_net = (SELECT sum(line_net) FROM purchase_order_lines WHERE order_id = o.id),
    total_vat = (SELECT sum(line_vat) FROM purchase_order_lines WHERE order_id = o.id),
    total_gross = (SELECT sum(line_gross) FROM purchase_order_lines WHERE order_id = o.id)
FROM v915_ctx c WHERE o.id IN (SELECT id FROM v915_po);
