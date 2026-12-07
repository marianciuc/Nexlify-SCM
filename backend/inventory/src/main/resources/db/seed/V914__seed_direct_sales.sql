-- Dev-only demo data (profile local) for direct sales and purchases (WS-2) of Agro-Pol (…020): three counterparties,
-- a trade price list with quantity tiers, an individual price, one CONFIRMED sales order ZS/2026/12/0001 and one SENT
-- purchase order ZZ/2026/12/0001. No WZ/PZ: stock stays as the other seeds leave it. Ids 914…; every insert is
-- ON CONFLICT DO NOTHING. Products (first two ACTIVE by sku) and the warehouse (first by code) come from existing
-- Agro-Pol rows: when they are missing the dependent inserts produce no rows.

-- ---------------------------------------------------------------- counterparties
-- NIPs have valid checksums (weights 6,5,7,2,3,4,5,6,7 mod 11) and differ from the seller NIPs of the other seeds.
INSERT INTO counterparties (id, company_id, name, short_name, nip, street, postal_code, city, country, email, phone,
    is_customer, is_supplier, payment_term_days, discount_pct, status, created_at, created_by, updated_at, updated_by)
VALUES
 ('91400000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'Hurtownia Północ sp. z o.o.',
  'Hurtownia Północ', '5841234561', 'ul. Portowa 12', '70-001', 'Szczecin', 'PL', 'zakupy@hurtownia-polnoc.example',
  '+48 91 555 01 01', TRUE, FALSE, 21, 5.00, 'ACTIVE', '2026-12-01 09:00+01', 'demo', '2026-12-01 09:00+01', 'demo'),
 ('91400000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', 'Sklep Nadmorski Anna Lis',
  'Sklep Nadmorski', '7310098764', 'ul. Morska 4', '78-100', 'Kołobrzeg', 'PL', 'sklep@nadmorski.example',
  '+48 94 555 02 02', TRUE, FALSE, 14, 0.00, 'ACTIVE', '2026-12-01 09:05+01', 'demo', '2026-12-01 09:05+01', 'demo'),
 ('91400000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000020', 'Dostawca Rolny sp. z o.o.',
  'Dostawca Rolny', '8126674315', 'ul. Polna 7', '64-000', 'Kościan', 'PL', 'handel@dostawca-rolny.example',
  '+48 65 555 03 03', FALSE, TRUE, 30, 0.00, 'ACTIVE', '2026-12-01 09:10+01', 'demo', '2026-12-01 09:10+01', 'demo')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- the demo products and the warehouse
CREATE TEMP TABLE v914_products ON COMMIT DROP AS
SELECT id, vat_rate, base_unit, row_number() OVER (ORDER BY sku) AS n
FROM (SELECT id, sku, vat_rate, base_unit FROM products
      WHERE company_id = '00000000-0000-0000-0000-000000000020' AND status = 'ACTIVE' ORDER BY sku LIMIT 2) p;

CREATE TEMP TABLE v914_wh ON COMMIT DROP AS
SELECT id FROM warehouses WHERE owner_company_id = '00000000-0000-0000-0000-000000000020' ORDER BY code LIMIT 1;

-- ---------------------------------------------------------------- price list "Cennik hurtowy", two tiers on product 1
INSERT INTO trade_price_lists (id, company_id, name, valid_from, valid_to, active, created_at, updated_at)
VALUES ('91400000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'Cennik hurtowy', NULL, NULL,
        TRUE, '2026-12-01 09:15+01', '2026-12-01 09:15+01')
ON CONFLICT DO NOTHING;

INSERT INTO trade_price_list_items (id, price_list_id, product_id, min_qty, net_price)
SELECT t.id::uuid, '91400000-0000-0000-0000-000000000010', p.id, t.min_qty, t.net_price
FROM v914_products p, (VALUES ('91400000-0000-0000-0000-000000000011', 1, 20.0000),
                              ('91400000-0000-0000-0000-000000000012', 50, 18.0000)) AS t(id, min_qty, net_price)
WHERE p.n = 1
ON CONFLICT DO NOTHING;

UPDATE counterparties SET price_list_id = '91400000-0000-0000-0000-000000000010'
WHERE id = '91400000-0000-0000-0000-000000000001' AND price_list_id IS NULL
  AND EXISTS (SELECT 1 FROM trade_price_lists WHERE id = '91400000-0000-0000-0000-000000000010');

-- an individual price of Sklep Nadmorski for product 1
INSERT INTO counterparty_prices (id, counterparty_id, product_id, min_qty, net_price, valid_from, valid_to)
SELECT '91400000-0000-0000-0000-000000000020', '91400000-0000-0000-0000-000000000002', p.id, 1, 19.5000, NULL, NULL
FROM v914_products p WHERE p.n = 1
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- sales order ZS/2026/12/0001 (CONFIRMED)
-- Hurtownia Północ, price list + 5 % counterparty discount: product 1 x 60 falls in the 50+ tier, 18.00 x 0.95 = 17.1000
-- (PRICE_LIST); product 2 x 10 has no tier and is priced by hand (MANUAL). Net = round2(price x qty), VAT per product rate.
CREATE TEMP TABLE v914_sales_lines ON COMMIT DROP AS
SELECT l.id, l.line_no, p.id AS product_id, p.base_unit, l.qty, l.price, l.source, p.vat_rate,
       round(l.price * l.qty, 2) AS line_net,
       CASE WHEN p.vat_rate ~ '^[0-9]+$' THEN round(round(l.price * l.qty, 2) * p.vat_rate::numeric / 100, 2) ELSE 0 END AS line_vat
FROM v914_products p JOIN (VALUES
    ('91400000-0000-0000-0000-000000000031'::uuid, 1, 1::bigint, 60, 17.1000, 'PRICE_LIST'),
    ('91400000-0000-0000-0000-000000000032'::uuid, 2, 2::bigint, 10, 24.0000, 'MANUAL')) AS l(id, line_no, n, qty, price, source)
    ON l.n = p.n;

INSERT INTO sales_orders (id, company_id, number, status, counterparty_id, cp_name, cp_nip, cp_address, warehouse_id,
    order_date, due_date, payment_term_days, customer_ref, note, total_net, total_vat, total_gross, invoice_status,
    created_at, created_by, updated_at, updated_by, confirmed_at)
SELECT '91400000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000020', 'ZS/2026/12/0001', 'CONFIRMED',
       c.id, c.name, c.nip, c.street || ', ' || c.postal_code || ' ' || c.city, w.id,
       DATE '2026-12-03', DATE '2026-12-03' + c.payment_term_days, c.payment_term_days, 'ZAM-HP-1203',
       'Dostawa po potwierdzeniu, odbiór własny.',
       (SELECT sum(line_net) FROM v914_sales_lines), (SELECT sum(line_vat) FROM v914_sales_lines),
       (SELECT sum(line_net + line_vat) FROM v914_sales_lines), 'NOT_INVOICED',
       '2026-12-03 09:30+01', 'demo', '2026-12-03 09:45+01', 'demo', '2026-12-03 09:45+01'
FROM counterparties c, v914_wh w
WHERE c.id = '91400000-0000-0000-0000-000000000001'
  AND EXISTS (SELECT 1 FROM v914_sales_lines)
ON CONFLICT DO NOTHING;

INSERT INTO sales_order_lines (id, order_id, line_no, product_id, unit_code, quantity, base_quantity, net_price,
    discount_pct, price_source, vat_rate, line_net, line_vat, line_gross, issued_base)
SELECT l.id, '91400000-0000-0000-0000-000000000030', l.line_no, l.product_id, l.base_unit, l.qty, l.qty, l.price, 0,
       l.source, l.vat_rate, l.line_net, l.line_vat, l.line_net + l.line_vat, 0
FROM v914_sales_lines l
WHERE EXISTS (SELECT 1 FROM sales_orders WHERE id = '91400000-0000-0000-0000-000000000030')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- purchase order ZZ/2026/12/0001 (SENT)
CREATE TEMP TABLE v914_purchase_lines ON COMMIT DROP AS
SELECT l.id, l.line_no, p.id AS product_id, p.base_unit, l.qty, l.price, p.vat_rate,
       round(l.price * l.qty, 2) AS line_net,
       CASE WHEN p.vat_rate ~ '^[0-9]+$' THEN round(round(l.price * l.qty, 2) * p.vat_rate::numeric / 100, 2) ELSE 0 END AS line_vat
FROM v914_products p JOIN (VALUES
    ('91400000-0000-0000-0000-000000000041'::uuid, 1, 1::bigint, 200, 12.5000),
    ('91400000-0000-0000-0000-000000000042'::uuid, 2, 2::bigint, 100, 8.4000)) AS l(id, line_no, n, qty, price)
    ON l.n = p.n;

INSERT INTO purchase_orders (id, company_id, number, status, counterparty_id, cp_name, cp_nip, cp_address, warehouse_id,
    order_date, expected_date, supplier_ref, note, total_net, total_vat, total_gross, created_at, created_by,
    updated_at, updated_by, sent_at)
SELECT '91400000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000020', 'ZZ/2026/12/0001', 'SENT',
       c.id, c.name, c.nip, c.street || ', ' || c.postal_code || ' ' || c.city, w.id,
       DATE '2026-12-04', DATE '2026-12-11', 'DR/12/0457', 'Uzupełnienie zapasu przed świętami.',
       (SELECT sum(line_net) FROM v914_purchase_lines), (SELECT sum(line_vat) FROM v914_purchase_lines),
       (SELECT sum(line_net + line_vat) FROM v914_purchase_lines),
       '2026-12-04 10:00+01', 'demo', '2026-12-04 10:20+01', 'demo', '2026-12-04 10:20+01'
FROM counterparties c, v914_wh w
WHERE c.id = '91400000-0000-0000-0000-000000000003'
  AND EXISTS (SELECT 1 FROM v914_purchase_lines)
ON CONFLICT DO NOTHING;

INSERT INTO purchase_order_lines (id, order_id, line_no, product_id, unit_code, quantity, base_quantity, net_price,
    vat_rate, line_net, line_vat, line_gross, received_base)
SELECT l.id, '91400000-0000-0000-0000-000000000040', l.line_no, l.product_id, l.base_unit, l.qty, l.qty, l.price,
       l.vat_rate, l.line_net, l.line_vat, l.line_net + l.line_vat, 0
FROM v914_purchase_lines l
WHERE EXISTS (SELECT 1 FROM purchase_orders WHERE id = '91400000-0000-0000-0000-000000000040')
ON CONFLICT DO NOTHING;

-- The order numbers above use the ZS / ZZ counters of December 2026: keep the counters ahead of them, so that the next
-- order of the month is …/0002. Bumped only when the order really exists.
INSERT INTO document_counters (company_id, prefix, period, last_value)
SELECT '00000000-0000-0000-0000-000000000020', 'ZS', '2026/12', 1
WHERE EXISTS (SELECT 1 FROM sales_orders WHERE id = '91400000-0000-0000-0000-000000000030')
ON CONFLICT (company_id, prefix, period) DO UPDATE SET last_value = GREATEST(document_counters.last_value, 1);
INSERT INTO document_counters (company_id, prefix, period, last_value)
SELECT '00000000-0000-0000-0000-000000000020', 'ZZ', '2026/12', 1
WHERE EXISTS (SELECT 1 FROM purchase_orders WHERE id = '91400000-0000-0000-0000-000000000040')
ON CONFLICT (company_id, prefix, period) DO UPDATE SET last_value = GREATEST(document_counters.last_value, 1);
