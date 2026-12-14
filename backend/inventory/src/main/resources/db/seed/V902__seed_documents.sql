-- Dev-only demo stock documents and stocktakes (profile local), consistent with V900 and the frontend fixtures
-- (warehouse/documents.ts, batches.ts, stocktakes.ts). Ids: batches 4902…, documents 4903…, stocktakes 4904….

-- ---------------------------------------------------------------- 1. Figma story of Agro-Pol SZC1 (SCR-303…310)
-- PZ/SZC1/2026/11/0042 (Stretch-Pol, transport 940.00 by weight) → batches F-2611-07 and T-2611-02,
-- MM 200 × F-2611-07 to WAW1, WZ 240 to Hurtownia Bałtyk, a cancelled RW and a draft PZK (+180.00 transport).
INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, receipt_no, received_at, supplier_name, expires_at, location, received, on_hand, unit_cost, pending_cost_delta) VALUES
 ('49020000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', '30000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', 'F-2611-07', 'PZ/SZC1/2026/11/0042', '2026-11-12 10:42:00+01', 'Stretch-Pol sp. z o.o.', '2028-03-31', 'A-03-2', 1200, 760, 13.0267, 0.1200),
 ('49020000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', '30000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000001', 'T-2611-02', 'PZ/SZC1/2026/11/0042', '2026-11-12 10:42:00+01', 'Stretch-Pol sp. z o.o.', NULL, 'D-01-3', 3600, 3600, 1.6022, 0.0100),
 ('49020000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000020', '30000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 'F-2611-07', 'MM/SZC1/2026/11/0009', '2026-11-13 14:05:00+01', 'Stretch-Pol sp. z o.o.', '2028-03-31', 'PRZYJĘCIA', 200, 200, 13.0267, NULL);

INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, target, target_short, order_no, buyer_company_id, buyer_name, delivered, quantity, balance_after, unit_cost) VALUES
 ('49020100-0000-0000-0000-000000000001', '49020000-0000-0000-0000-000000000001', '2026-11-12 10:42:00+01', 'PZ/SZC1/2026/11/0042', 'PZ', 'przyjęcie od Stretch-Pol sp. z o.o.', 'Stretch-Pol sp. z o.o.', NULL, NULL, NULL, NULL, 1200, 1200, 13.0267),
 ('49020100-0000-0000-0000-000000000002', '49020000-0000-0000-0000-000000000001', '2026-11-13 14:05:00+01', 'MM/SZC1/2026/11/0009', 'MM', 'SZC1 → WAW1 (przesunięcie)', 'WAW1', NULL, NULL, NULL, NULL, -200, 1000, 13.0267),
 ('49020100-0000-0000-0000-000000000003', '49020000-0000-0000-0000-000000000001', '2026-11-14 09:40:00+01', 'WZ/SZC1/2026/11/0305', 'WZ', 'Hurtownia Bałtyk sp. z o.o. · ZAM/2026/11/0131', 'Hurtownia Bałtyk', 'ZAM/2026/11/0131', '00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.', TRUE, -240, 760, 13.0267),
 ('49020100-0000-0000-0000-000000000004', '49020000-0000-0000-0000-000000000002', '2026-11-12 10:42:00+01', 'PZ/SZC1/2026/11/0042', 'PZ', 'przyjęcie od Stretch-Pol sp. z o.o.', 'Stretch-Pol sp. z o.o.', NULL, NULL, NULL, NULL, 3600, 3600, 1.6022),
 ('49020100-0000-0000-0000-000000000005', '49020000-0000-0000-0000-000000000002', '2026-11-15 10:00:00+01', 'RW/SZC1/2026/11/0004', 'RW', 'uszkodzenie przy rozładunku', 'RW', NULL, NULL, NULL, NULL, -20, 3580, 1.6022),
 ('49020100-0000-0000-0000-000000000006', '49020000-0000-0000-0000-000000000002', '2026-11-15 12:00:00+01', 'RW/SZC1/2026/11/0004', 'RW', 'storno RW/SZC1/2026/11/0004 · błędna partia', 'storno', NULL, NULL, NULL, NULL, 20, 3600, 1.6022),
 ('49020100-0000-0000-0000-000000000007', '49020000-0000-0000-0000-000000000003', '2026-11-13 14:05:00+01', 'MM/SZC1/2026/11/0009', 'MM', 'SZC1 → WAW1 (przesunięcie)', 'SZC1', NULL, NULL, NULL, NULL, 200, 200, 13.0267);

INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point, notify) VALUES
 (md5('sl-30000000-0000-0000-0000-00000000000110000000-0000-0000-0000-000000000002')::uuid, '30000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 0, '["WSV"]'),
 (md5('sl-30000000-0000-0000-0000-00000000000410000000-0000-0000-0000-000000000001')::uuid, '30000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000001', 0, '["WSV"]')
ON CONFLICT (offer_id, warehouse_id) DO NOTHING;

INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, target_warehouse_id, doc_date, supplier_name, supplier_doc_no, reason, transport, note, ref_doc_no, correction, costs, counterparty, order_no, auto_trip_no, value, created_by, created_at, posted_at, posted_by, cancelled_at, cancelled_by, cancel_reason) VALUES
 ('49030000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'PZ', 'PZ/SZC1/2026/11/0042', 'POSTED', '10000000-0000-0000-0000-000000000001', NULL, '2026-11-12', 'Stretch-Pol sp. z o.o.', 'FV 1187/11/2026', NULL, NULL, NULL, NULL, NULL,
  '[{"id":"c1","kind":"TRANSPORT","note":"Trans-Bałtyk, FV 4410","amount":"940.00","key":"weight"},{"id":"c2","kind":"INSURANCE","amount":"0.00","key":"value"}]',
  'Stretch-Pol sp. z o.o. · FV 1187/11/2026', NULL, NULL, 21400.00, 'Piotr Zieliński', '2026-11-12 10:20:00+01', '2026-11-12 10:42:00+01', 'Piotr Zieliński', NULL, NULL, NULL),
 ('49030000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', 'MM', 'MM/SZC1/2026/11/0009', 'POSTED', '10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', '2026-11-13', NULL, NULL, NULL, 'PLATFORM_TRIP', NULL, NULL, NULL, '[]',
  'SZC1 → WAW1 (przesunięcie)', NULL, NULL, 2606.00, 'Piotr Zieliński', '2026-11-13 13:50:00+01', '2026-11-13 14:05:00+01', 'Piotr Zieliński', NULL, NULL, NULL),
 ('49030000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000020', 'WZ', 'WZ/SZC1/2026/11/0305', 'POSTED', '10000000-0000-0000-0000-000000000001', NULL, '2026-11-14', NULL, NULL, NULL, NULL, NULL, NULL, NULL, '[]',
  'Hurtownia Bałtyk sp. z o.o. · ZAM/2026/11/0131', 'ZAM/2026/11/0131', 'TR-0412', 3127.20, 'SYSTEM', '2026-11-14 09:40:00+01', '2026-11-14 09:40:00+01', 'SYSTEM', NULL, NULL, NULL),
 ('49030000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000020', 'RW', 'RW/SZC1/2026/11/0004', 'CANCELLED', '10000000-0000-0000-0000-000000000001', NULL, '2026-11-15', NULL, NULL, 'DAMAGE', NULL, 'uszkodzenie przy rozładunku', NULL, NULL, '[]',
  'uszkodzenie przy rozładunku', NULL, NULL, 32.00, 'Piotr Zieliński', '2026-11-15 09:50:00+01', '2026-11-15 10:00:00+01', 'Piotr Zieliński', '2026-11-15 12:00:00+01', 'Piotr Zieliński', 'błędna partia'),
 ('49030000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000020', 'PZK', 'PZK/SZC1/2026/11/0003', 'DRAFT', '10000000-0000-0000-0000-000000000001', NULL, '2026-11-15', NULL, NULL, NULL, NULL, 'dopłata za transport (faktura korygująca Trans-Bałtyk 4410/K)', 'PZ/SZC1/2026/11/0042',
  '{"costKind":"TRANSPORT","amount":"180.00","key":"weight"}', '[]',
  'korekta do PZ/SZC1/2026/11/0042', NULL, NULL, 180.00, 'Piotr Zieliński', '2026-11-15 11:00:00+01', NULL, NULL, NULL, NULL, NULL),
 ('49030000-0000-0000-0000-000000000006', '00000000-0000-0000-0000-000000000020', 'PZ', NULL, 'DRAFT', '10000000-0000-0000-0000-000000000001', NULL, '2026-11-22', 'Chemia-Prod sp. z o.o.', 'FV 91/11', NULL, NULL, NULL, NULL, NULL,
  '[{"id":"c1","kind":"TRANSPORT","note":"Chemia-Prod, dostawa","amount":"120.00","key":"value"}]',
  'Chemia-Prod sp. z o.o. · FV 91/11', NULL, NULL, 3648.00, 'Piotr Zieliński', '2026-11-22 08:30:00+01', NULL, NULL, NULL, NULL, NULL);

INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, batch_id, product_name, short_name, gtin, unit, batch_no, expires_at, quantity, price, weight_kg_per_unit, allocated, unit_cost, value) VALUES
 ('49031000-0000-0000-0000-000000000001', '49030000-0000-0000-0000-000000000001', 1, 'l1', '30000000-0000-0000-0000-000000000001', '49020000-0000-0000-0000-000000000001', 'Folia stretch 23 µm, 500 mm, 2,4 kg', 'Folia stretch 23 µm', '5901234123457', 'szt.', 'F-2611-07', '2028-03-31', 1200, 12.40, 2.4, 752.00, 13.03, 15632.00),
 ('49031000-0000-0000-0000-000000000002', '49030000-0000-0000-0000-000000000001', 2, 'l2', '30000000-0000-0000-0000-000000000004', '49020000-0000-0000-0000-000000000002', 'Taśma pakowa 48 mm × 66 m, brązowa', 'Taśma pakowa 48 mm', '5901234567012', 'szt.', 'T-2611-02', NULL, 3600, 1.55, 0.2, 188.00, 1.60, 5768.00),
 ('49031000-0000-0000-0000-000000000003', '49030000-0000-0000-0000-000000000002', 1, 'l1', '30000000-0000-0000-0000-000000000001', '49020000-0000-0000-0000-000000000001', 'Folia stretch 23 µm, 500 mm, 2,4 kg', 'Folia stretch 23 µm', '5901234123457', 'szt.', 'F-2611-07', '2028-03-31', 200, 13.0267, 2.4, 0, 13.03, 2606.00),
 ('49031000-0000-0000-0000-000000000004', '49030000-0000-0000-0000-000000000003', 1, 'l1', '30000000-0000-0000-0000-000000000001', '49020000-0000-0000-0000-000000000001', 'Folia stretch 23 µm, 500 mm, 2,4 kg', 'Folia stretch 23 µm', '5901234123457', 'szt.', 'F-2611-07', '2028-03-31', 240, 13.0267, 2.4, 0, 13.03, 3127.20),
 ('49031000-0000-0000-0000-000000000005', '49030000-0000-0000-0000-000000000004', 1, 'l1', '30000000-0000-0000-0000-000000000004', '49020000-0000-0000-0000-000000000002', 'Taśma pakowa 48 mm × 66 m, brązowa', 'Taśma pakowa 48 mm', '5901234567012', 'szt.', 'T-2611-02', NULL, 20, 1.6022, 0.2, 0, 1.60, 32.00),
 ('49031000-0000-0000-0000-000000000006', '49030000-0000-0000-0000-000000000005', 1, 'l1', '30000000-0000-0000-0000-000000000001', '49020000-0000-0000-0000-000000000001', 'Folia stretch 23 µm, 500 mm, 2,4 kg', 'Folia stretch 23 µm', '5901234123457', 'szt.', 'F-2611-07', '2028-03-31', 1200, 12.40, 2.4, 144.00, 13.15, 144.00),
 ('49031000-0000-0000-0000-000000000007', '49030000-0000-0000-0000-000000000005', 2, 'l2', '30000000-0000-0000-0000-000000000004', '49020000-0000-0000-0000-000000000002', 'Taśma pakowa 48 mm × 66 m, brązowa', 'Taśma pakowa 48 mm', '5901234567012', 'szt.', 'T-2611-02', NULL, 3600, 1.55, 0.2, 36.00, 1.61, 36.00),
 ('49031000-0000-0000-0000-000000000008', '49030000-0000-0000-0000-000000000006', 1, 'l1', '30000000-0000-0000-0000-000000000008', NULL, 'Środek czyszczący ChemPol Pro 5 l', 'ChemPol Pro 5 l', '5907712000418', 'szt.', 'C-2611-08', '2027-11-30', 120, 29.40, 5.3, 120.00, 30.40, 3648.00);

-- ---------------------------------------------------------------- 2. Posted PZ / WZ behind every V900 batch card
-- One PZ per seed batch receipt (receipt_no) and one WZ per seed issue document, so SCR-306/310 and the batch card links resolve.
INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date, supplier_name, counterparty, value, created_by, created_at, posted_at, posted_by)
SELECT md5('doc-pz-' || b.id::text)::uuid, b.seller_company_id, 'PZ', b.receipt_no, 'POSTED', b.warehouse_id,
       (b.received_at AT TIME ZONE 'Europe/Warsaw')::date, b.supplier_name, b.supplier_name, ROUND(b.received * ROUND(b.unit_cost, 2), 2),
       'Piotr Zieliński', b.received_at, b.received_at, 'Piotr Zieliński'
FROM batches b
WHERE b.id::text LIKE '40000000-%'
ON CONFLICT (owner_company_id, number) DO NOTHING;

INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, batch_id, product_name, short_name, gtin, unit, batch_no, expires_at, quantity, price, weight_kg_per_unit, allocated, unit_cost, value)
SELECT md5('docl-pz-' || b.id::text)::uuid, md5('doc-pz-' || b.id::text)::uuid, 1, 'l1', b.offer_id, b.id, mp.name, mp.name, mp.gtin, o.unit,
       b.batch_no, b.expires_at, b.received, b.unit_cost, o.weight_kg, 0, ROUND(b.unit_cost, 2), ROUND(b.received * ROUND(b.unit_cost, 2), 2)
FROM batches b
JOIN offers o ON o.id = b.offer_id
JOIN master_products mp ON mp.id = o.master_product_id
WHERE b.id::text LIKE '40000000-%'
  AND EXISTS (SELECT 1 FROM stock_documents d WHERE d.id = md5('doc-pz-' || b.id::text)::uuid);

INSERT INTO stock_documents (id, owner_company_id, type, number, status, warehouse_id, doc_date, counterparty, order_no, value, created_by, created_at, posted_at, posted_by)
SELECT DISTINCT ON (b.seller_company_id, m.document_no)
       md5('doc-wz-' || b.seller_company_id::text || m.document_no)::uuid, b.seller_company_id, 'WZ', m.document_no, 'POSTED', b.warehouse_id,
       (m.at AT TIME ZONE 'Europe/Warsaw')::date, m.target || ' · ' || m.order_no, m.order_no, 0, 'SYSTEM', m.at, m.at, 'SYSTEM'
FROM batch_movements m
JOIN batches b ON b.id = m.batch_id
WHERE m.document_type = 'WZ' AND b.id::text LIKE '40000000-%'
ORDER BY b.seller_company_id, m.document_no, m.at, m.id
ON CONFLICT (owner_company_id, number) DO NOTHING;

INSERT INTO stock_document_lines (id, document_id, line_no, line_key, offer_id, batch_id, product_name, short_name, gtin, unit, batch_no, expires_at, quantity, price, weight_kg_per_unit, allocated, unit_cost, value)
SELECT md5('docl-wz-' || m.id::text)::uuid, md5('doc-wz-' || b.seller_company_id::text || m.document_no)::uuid,
       ROW_NUMBER() OVER w, 'l' || ROW_NUMBER() OVER w, b.offer_id, b.id, mp.name, mp.name, mp.gtin, o.unit,
       b.batch_no, b.expires_at, -m.quantity, m.unit_cost, o.weight_kg, 0, ROUND(m.unit_cost, 2), ROUND(-m.quantity * ROUND(m.unit_cost, 2), 2)
FROM batch_movements m
JOIN batches b ON b.id = m.batch_id
JOIN offers o ON o.id = b.offer_id
JOIN master_products mp ON mp.id = o.master_product_id
WHERE m.document_type = 'WZ' AND b.id::text LIKE '40000000-%'
  AND EXISTS (SELECT 1 FROM stock_documents d WHERE d.id = md5('doc-wz-' || b.seller_company_id::text || m.document_no)::uuid)
WINDOW w AS (PARTITION BY b.seller_company_id, m.document_no ORDER BY m.at, m.id);

UPDATE stock_documents d SET value = s.total
FROM (SELECT document_id, SUM(value) AS total FROM stock_document_lines GROUP BY document_id) s
WHERE d.id = s.document_id AND d.type = 'WZ' AND d.created_by = 'SYSTEM' AND d.value = 0;

-- ---------------------------------------------------------------- 3. Stocktakes (SCR-311 / SCR-312)
-- In progress: Agro-Pol SZC1, zone A (blind), every line counted — one shortage above the tolerance (RECOUNT),
-- one surplus within it (TOLERANCE).
INSERT INTO stocktakes (id, owner_company_id, warehouse_id, number, zone_id, blind, counter_name, status, positions, started_at, started_by) VALUES
 ('49040000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', '10000000-0000-0000-0000-000000000001', 'INW/SZC1/2026/11/0004', 'SZC1-A', TRUE, 'Piotr Zieliński', 'COUNTED', 4, '2026-11-22 07:00:00+01', 'Piotr Zieliński');

INSERT INTO stocktake_lines (id, stocktake_id, line_no, batch_id, location, batch_no, product_name, expected, counted, recounted, unit_cost, counted_at)
SELECT md5('stl-' || b.id::text)::uuid, '49040000-0000-0000-0000-000000000001', ROW_NUMBER() OVER (ORDER BY b.location, b.batch_no),
       b.id, b.location, b.batch_no, mp.name, b.on_hand,
       b.on_hand + CASE b.batch_no WHEN 'L2026-0412' THEN -4 WHEN 'TP-AG-01' THEN 1 ELSE 0 END,
       FALSE, b.unit_cost, '2026-11-22 09:30:00+01'
FROM batches b
JOIN offers o ON o.id = b.offer_id
JOIN master_products mp ON mp.id = o.master_product_id
WHERE b.warehouse_id = '10000000-0000-0000-0000-000000000001'
  AND b.seller_company_id = '00000000-0000-0000-0000-000000000020'
  AND b.location LIKE 'A-%' AND b.on_hand > 0
  AND (b.id::text LIKE '40000000-%' OR b.id::text LIKE '49020000-%');

UPDATE stocktakes s SET positions = (SELECT COUNT(*) FROM stocktake_lines l WHERE l.stocktake_id = s.id)
WHERE s.id = '49040000-0000-0000-0000-000000000001';

-- Posted last month (archived sheet, totals only).
INSERT INTO stocktakes (id, owner_company_id, warehouse_id, number, zone_id, blind, counter_name, status, positions, started_at, started_by, posted_at, posted_by, posted_differences, posted_value) VALUES
 ('49040000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', '10000000-0000-0000-0000-000000000002', 'INW/WAW1/2026/10/0002', 'WAW1-R', FALSE, 'Ewa Lis', 'POSTED', 2, '2026-10-24 15:00:00+02', 'Ewa Lis', '2026-10-24 17:10:00+02', 'Ewa Lis', 0, 0.00);

-- ---------------------------------------------------------------- 4. Numbering continues after the seeded numbers
INSERT INTO stock_document_sequences (warehouse_id, type, period, last_no)
SELECT warehouse_id, type, period, MAX(seq) FROM (
    SELECT warehouse_id, type, split_part(number, '/', 3) || '/' || split_part(number, '/', 4) AS period,
           split_part(number, '/', 5)::int AS seq
    FROM stock_documents WHERE number ~ '^[A-Z]+/[A-Z0-9]+/[0-9]{4}/[0-9]{2}/[0-9]+$'
    UNION ALL
    SELECT warehouse_id, 'INW', split_part(number, '/', 3) || '/' || split_part(number, '/', 4), split_part(number, '/', 5)::int
    FROM stocktakes WHERE number ~ '^INW/[A-Z0-9]+/[0-9]{4}/[0-9]{2}/[0-9]+$'
) n
GROUP BY warehouse_id, type, period
ON CONFLICT (warehouse_id, type, period) DO UPDATE SET last_no = GREATEST(stock_document_sequences.last_no, EXCLUDED.last_no);
