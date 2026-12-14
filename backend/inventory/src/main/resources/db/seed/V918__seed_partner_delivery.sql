-- Dev-only demo data (profile local) for the WS-6 partner fleet: Mega-Trade (…0030) sold 100 rolls of packing tape to a
-- Kraków customer from warehouse KRK1 and delivered them with its own van. Sales order ZS/2026/12/0001 (delivery mode
-- OWN_FLEET, Kraków address, fully issued by WZ/KRK1/2026/12/0001, delivered 2026-12-09). The logistic seed holds the
-- matching DIRECT shipment DW/2026/12/0001 (trip TW-0001). Ids 918…; every insert is ON CONFLICT DO NOTHING and the
-- statements match nothing when the Mega-Trade warehouse / product / batch of the earlier seeds are missing.

-- ---------------------------------------------------------------- counterparty in Kraków (NIP with a valid checksum)
INSERT INTO counterparties (id, company_id, name, short_name, nip, street, postal_code, city, country, email, phone,
    is_customer, is_supplier, payment_term_days, discount_pct, status, created_at, created_by, updated_at, updated_by)
VALUES
 ('91800000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000030', 'Sklep Krakowski Hurt sp. z o.o.',
  'Sklep Krakowski Hurt', '6762410107', 'ul. Floriańska 18', '31-019', 'Kraków', 'PL', 'zamowienia@krakowski-hurt.example',
  '+48 12 555 04 04', TRUE, FALSE, 14, 0.00, 'ACTIVE', '2026-12-05 09:00+01', 'demo', '2026-12-05 09:00+01', 'demo')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- context: warehouse KRK1, product TP-48-66, its batch
CREATE TEMP TABLE v918_ctx ON COMMIT DROP AS
SELECT w.id AS wh, p.id AS product, p.base_unit AS unit, p.vat_rate AS vat, p.name AS pname, p.gtin AS gtin,
       b.id AS batch, b.batch_no AS batch_no, b.unit_cost AS cost, b.on_hand AS on_hand
FROM warehouses w
JOIN products p ON p.company_id = w.owner_company_id AND p.sku = 'TP-48-66' AND p.status = 'ACTIVE'
JOIN batches b ON b.warehouse_id = w.id AND b.offer_id = p.id AND b.on_hand >= 100
WHERE w.owner_company_id = '00000000-0000-0000-0000-000000000030' AND w.code = 'KRK1'
ORDER BY b.received_at DESC
LIMIT 1;

-- ---------------------------------------------------------------- sales order ZS/2026/12/0001 of Mega-Trade
-- 100 x 2.9000 net = 290.00, VAT 23 % = 66.70, gross 356.70.
INSERT INTO sales_orders (id, company_id, number, status, counterparty_id, cp_name, cp_nip, cp_address, warehouse_id,
    order_date, due_date, payment_term_days, customer_ref, note, total_net, total_vat, total_gross, invoice_status,
    created_at, created_by, updated_at, updated_by, confirmed_at, closed_at,
    delivery_mode, delivery_street, delivery_postal_code, delivery_city, delivery_lat, delivery_lng, delivery_date,
    delivery_window_from, delivery_window_to, delivery_note, delivery_status, shipment_number, delivered_at)
SELECT '91800000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000030', 'ZS/2026/12/0001', 'ISSUED',
       c.id, c.name, c.nip, c.street || ', ' || c.postal_code || ' ' || c.city, x.wh,
       DATE '2026-12-07', DATE '2026-12-07' + c.payment_term_days, c.payment_term_days, 'ZAM-KR-1207',
       'Dostawa własna Mega-Trade do sklepu w Krakowie.', 290.00, 66.70, 356.70, 'NOT_INVOICED',
       '2026-12-07 10:00+01', 'demo', '2026-12-09 09:20+01', 'demo', '2026-12-07 10:15+01', NULL,
       'OWN_FLEET', c.street, c.postal_code, c.city, 50.0647, 19.9450, DATE '2026-12-09', TIME '08:00', TIME '16:00',
       'Wejście od podwórza, dzwonić do recepcji.', 'DELIVERED', 'DW/2026/12/0001', '2026-12-09 09:20+01'
FROM counterparties c, v918_ctx x
WHERE c.id = '91800000-0000-0000-0000-000000000001'
ON CONFLICT DO NOTHING;

INSERT INTO sales_order_lines (id, order_id, line_no, product_id, unit_code, quantity, base_quantity, net_price,
    discount_pct, price_source, vat_rate, line_net, line_vat, line_gross, issued_base)
SELECT '91800000-0000-0000-0000-000000000031', '91800000-0000-0000-0000-000000000030', 1, x.product, x.unit, 100, 100,
       2.9000, 0, 'MANUAL', x.vat, 290.00, 66.70, 356.70, 100
FROM v918_ctx x
WHERE EXISTS (SELECT 1 FROM sales_orders WHERE id = '91800000-0000-0000-0000-000000000030')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- issued WZ/KRK1/2026/12/0001 and the stock effect
INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date, counterparty, order_no,
    value, created_by, created_at, posted_at, posted_by, counterparty_id, sales_order_id, trade_order_no)
SELECT '91800000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000030', 'WZ', 'WZ/KRK1/2026/12/0001',
       'POSTED', x.wh, DATE '2026-12-09', 'Sklep Krakowski Hurt sp. z o.o. · ZS/2026/12/0001', 'ZS/2026/12/0001',
       round(100 * x.cost, 2), 'demo', '2026-12-09 08:20+01', '2026-12-09 08:25+01', 'demo',
       '91800000-0000-0000-0000-000000000001', '91800000-0000-0000-0000-000000000030', 'ZS/2026/12/0001'
FROM v918_ctx x
WHERE EXISTS (SELECT 1 FROM sales_orders WHERE id = '91800000-0000-0000-0000-000000000030')
ON CONFLICT DO NOTHING;

INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, batch_id, product_name, short_name, gtin,
    unit, batch_no, quantity, price, weight_kg_per_unit, allocated, unit_cost, value, order_line_id)
SELECT '91800000-0000-0000-0000-000000000041', '91800000-0000-0000-0000-000000000040', 1, 'l1', x.product, x.batch,
       x.pname, left(x.pname, 40), x.gtin, 'szt.', x.batch_no, 100, 2.9000, 0.26, 0, round(x.cost, 2),
       round(100 * x.cost, 2), '91800000-0000-0000-0000-000000000031'
FROM v918_ctx x
WHERE EXISTS (SELECT 1 FROM stock_documents WHERE id = '91800000-0000-0000-0000-000000000040')
ON CONFLICT DO NOTHING;

-- stock leaves the batch once (the document row above is new only on the first run)
CREATE TEMP TABLE v918_new_line ON COMMIT DROP AS
SELECT l.id FROM stock_document_lines l
WHERE l.id = '91800000-0000-0000-0000-000000000041'
  AND NOT EXISTS (SELECT 1 FROM batch_movements m WHERE m.id = '91800000-0000-0000-0000-000000000042');

UPDATE batches b SET on_hand = b.on_hand - 100
FROM v918_ctx x
WHERE b.id = x.batch AND EXISTS (SELECT 1 FROM v918_new_line) AND b.on_hand >= 100 + b.reserved + b.blocked;

INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, target, target_short, order_id, order_no,
    buyer_company_id, buyer_name, delivered, quantity, balance_after, unit_cost, counterparty_id)
SELECT '91800000-0000-0000-0000-000000000042', x.batch, '2026-12-09 08:25+01', 'WZ/KRK1/2026/12/0001',
       'WZ', 'Sklep Krakowski Hurt sp. z o.o. · ZS/2026/12/0001', 'Sklep Krakowski Hurt',
       '91800000-0000-0000-0000-000000000030', 'ZS/2026/12/0001', NULL, 'Sklep Krakowski Hurt sp. z o.o.', TRUE,
       -100, (SELECT on_hand FROM batches WHERE id = x.batch), x.cost, '91800000-0000-0000-0000-000000000001'
FROM v918_ctx x, v918_new_line
ON CONFLICT DO NOTHING;

INSERT INTO trade_line_facts (document_line_id, kind, company_id, order_id, order_line_id, product_id, counterparty_id,
    warehouse_id, posted_at, base_quantity, amount_net, cost_net)
SELECT '91800000-0000-0000-0000-000000000041', 'SALE', '00000000-0000-0000-0000-000000000030',
       '91800000-0000-0000-0000-000000000030', '91800000-0000-0000-0000-000000000031', x.product,
       '91800000-0000-0000-0000-000000000001', x.wh, '2026-12-09 08:25+01', 100, 290.00, round(100 * x.cost, 2)
FROM v918_ctx x
WHERE EXISTS (SELECT 1 FROM stock_document_lines WHERE id = '91800000-0000-0000-0000-000000000041')
ON CONFLICT DO NOTHING;

-- the WZ number counter of KRK1 / December moves on (next WZ is 0002)
INSERT INTO stock_document_sequences (warehouse_id, type, period, last_no)
SELECT x.wh, 'WZ', '2026/12', 1 FROM v918_ctx x
ON CONFLICT (warehouse_id, type, period) DO UPDATE SET last_no = GREATEST(stock_document_sequences.last_no, 1);
