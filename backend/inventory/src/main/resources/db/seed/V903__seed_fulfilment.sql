-- Dev-only demo data (profile local) for transfers, rebalancing, the picking queue and the loading board of
-- Agro-Pol (…020), warehouse SZC1 (10000000-…001). Consistent with frontend/src/api/warehouse/{transfers,rebalance,fixtures}.ts,
-- adapted to the Agro-Pol offers seeded in V900. Ids: orders 6000…, reservations 6100…, reservation lines 6200…,
-- fulfilment orders 6300…, transfers 7000…, proposals 7100…; dates relative to the Warsaw day of the migration.

CREATE TEMP TABLE v903_day ON COMMIT DROP AS SELECT (now() AT TIME ZONE 'Europe/Warsaw')::date AS d;

-- ---------------------------------------------------------------- transfers (SCR-313 / SCR-314)
INSERT INTO stock_transfers (id, owner_company_id, number, from_warehouse_id, to_warehouse_id, offer_id, product_name, quantity,
    received_quantity, status, source, price_net, unit_cost_before, unit_cost_after, needed_by, created_at, created_by,
    trip_no, trip_note, run_no, driver_name, vehicle_plate, vehicle_type, scheduled_at, issued_at, departed_at, eta,
    received_at, mm_out, mm_in, updated_at)
VALUES ('70000000-0000-0000-0000-000000000019', '00000000-0000-0000-0000-000000000020', 'MM/2026/11/0019',
       '10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', '30000000-0000-0000-0000-000000000008',
       'Środek czyszczący ChemPol Pro 5 l', 120, NULL, 'IN_TRANSIT', 'REBALANCE', 150.00, 24.6000, 25.8500, NULL,
       now() - interval '1 day 4 hours', 'Marek Wiśniewski', 'TR-0412', 'droga do Warszawy', '1190', 'Tomasz Mazur',
       'ZS 4521K', 'SEMI', now() - interval '20 hours', now() - interval '3 hours', now() - interval '2 hours 30 minutes',
       now() + interval '3 hours', NULL, 'MM/SZC1/2026/11/0019', NULL, now()),
('70000000-0000-0000-0000-000000000018', '00000000-0000-0000-0000-000000000020', 'MM/2026/11/0018',
       '10000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000007',
       'Rękawice nitrylowe M, 100 szt.', 40, 40, 'RECEIVED', 'MANUAL', 150.00, 15.2000, 18.9500, NULL,
       now() - interval '7 days', 'Marek Wiśniewski', 'TR-0409', 'powrót', '1184', 'Jan Kowalczyk', 'WA 7714M', 'TRUCK',
       now() - interval '6 days 20 hours', now() - interval '6 days', now() - interval '5 days 23 hours',
       now() - interval '5 days 17 hours', now() - interval '5 days 16 hours', 'MM/WAW1/2026/11/0018',
       'MM/SZC1/2026/11/0018', now()),
('70000000-0000-0000-0000-000000000017', '00000000-0000-0000-0000-000000000020', 'MM/2026/11/0017',
       '10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', '30000000-0000-0000-0000-000000000001',
       'Folia stretch 23 µm, 500 mm, 2,4 kg', 120, NULL, 'PROPOSED', 'MANUAL', 150.00, 14.8000, 16.0500,
       (SELECT d FROM v903_day) + 5, now() - interval '5 days', 'Marek Wiśniewski', NULL, NULL, NULL, NULL, NULL, NULL,
       NULL, NULL, NULL, NULL, NULL, NULL, NULL, now());

-- RECEIVED transfer landed batch RN-2609 in SZC1 (same batch number, expiry and unit cost as in WAW1).
INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, receipt_no, received_at, supplier_name, expires_at, location, received, on_hand, unit_cost)
VALUES ('40000000-0000-0000-0000-000000000903', '00000000-0000-0000-0000-000000000020', '30000000-0000-0000-0000-000000000007',
        '10000000-0000-0000-0000-000000000001', 'RN-2609', 'MM/SZC1/2026/11/0018', now() - interval '5 days 16 hours',
        'SafeHand Ltd', '2029-09-01', 'A-08-03', 40, 40, 15.2000);
INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, target, target_short, quantity, balance_after, unit_cost)
VALUES ('40000000-0000-0000-0000-000000009031', '40000000-0000-0000-0000-000000000903', now() - interval '5 days 16 hours',
        'MM/SZC1/2026/11/0018', 'MM', 'Przesunięcie z WAW1 · MM/2026/11/0018', 'WAW1', 40, 40, 15.2000);

INSERT INTO stock_transfer_lines (id, transfer_id, seq, source_batch_id, qty, received_qty, dest_batch_id) VALUES
 ('70000000-0000-0000-0001-000000000019', '70000000-0000-0000-0000-000000000019', 1, '40000000-0000-0000-0000-000000000012', 120, NULL, NULL),
 ('70000000-0000-0000-0001-000000000018', '70000000-0000-0000-0000-000000000018', 1, '40000000-0000-0000-0000-000000000011', 40, 40, '40000000-0000-0000-0000-000000000903'),
 ('70000000-0000-0000-0001-000000000017', '70000000-0000-0000-0000-000000000017', 1, '40000000-0000-0000-0000-000000000001', 120, NULL, NULL);
-- PROPOSED transfer holds its quantity on the source batch until dispatch.
UPDATE batches SET reserved = reserved + 120 WHERE id = '40000000-0000-0000-0000-000000000001';

-- Transfer numbers above use the MM counter of November 2026: keep the counter ahead of them.
INSERT INTO document_counters (company_id, prefix, period, last_value)
VALUES ('00000000-0000-0000-0000-000000000020', 'MM', '2026/11', 19)
ON CONFLICT (company_id, prefix, period) DO UPDATE SET last_value = GREATEST(document_counters.last_value, 19);

-- ---------------------------------------------------------------- rebalancing (SCR-315, DRW-301)
INSERT INTO rebalance_settings (owner_company_id, min_cover_days, max_cover_days, target_cover_days, auto_propose, updated_at)
VALUES ('00000000-0000-0000-0000-000000000020', 7, 21, 14, TRUE, now());

INSERT INTO rebalance_proposals (id, owner_company_id, offer_id, product_name, from_warehouse_id, to_warehouse_id, qty,
    cover_from, cover_to, on_hand_from, on_hand_to, cover_after, benefit_net, transfer_price_net, valid_until, status, created_at)
VALUES
 ('71000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', '30000000-0000-0000-0000-000000000008',
  'Środek czyszczący ChemPol Pro 5 l', '10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 120,
  46.0, 4.0, 480, 60, 14.0, 1386.00, 150.00, now() + interval '1 day', 'PROPOSED', now()),
 ('71000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', '30000000-0000-0000-0000-000000000001',
  'Folia stretch 23 µm, 500 mm, 2,4 kg', '10000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002', 240,
  29.0, 6.0, NULL, NULL, NULL, 412.80, 218.90, now() + interval '1 day', 'PROPOSED', now());

-- ---------------------------------------------------------------- picking queue (SCR-316 / SCR-317)
-- Paid orders of Hurtownia Bałtyk (…010) at Agro-Pol: CONFIRMED (hard) reservations with FEFO batches in SZC1.
INSERT INTO reservations (id, order_id, seller_company_id, status, expires_at, created_at, updated_at) VALUES
 ('61000000-0000-0000-0000-000000000142', '60000000-0000-0000-0000-000000000142', '00000000-0000-0000-0000-000000000020', 'CONFIRMED', NULL, now() - interval '20 hours', now() - interval '18 hours'),
 ('61000000-0000-0000-0000-000000000139', '60000000-0000-0000-0000-000000000139', '00000000-0000-0000-0000-000000000020', 'CONFIRMED', NULL, now() - interval '22 hours', now() - interval '21 hours'),
 ('61000000-0000-0000-0000-000000000137', '60000000-0000-0000-0000-000000000137', '00000000-0000-0000-0000-000000000020', 'CONFIRMED', NULL, now() - interval '2 days', now() - interval '2 days'),
 ('61000000-0000-0000-0000-000000000128', '60000000-0000-0000-0000-000000000128', '00000000-0000-0000-0000-000000000020', 'CONFIRMED', NULL, now() - interval '3 days', now() - interval '3 days');

INSERT INTO reservation_lines (id, reservation_id, offer_id, batch_id, warehouse_id, qty, consumed_qty) VALUES
 ('62000000-0000-0000-0000-000000001421', '61000000-0000-0000-0000-000000000142', '30000000-0000-0000-0000-000000000008', '40000000-0000-0000-0000-000000000013', '10000000-0000-0000-0000-000000000001', 72, 0),
 ('62000000-0000-0000-0000-000000001422', '61000000-0000-0000-0000-000000000142', '30000000-0000-0000-0000-000000000004', '40000000-0000-0000-0000-000000000007', '10000000-0000-0000-0000-000000000001', 48, 0),
 ('62000000-0000-0000-0000-000000001391', '61000000-0000-0000-0000-000000000139', '30000000-0000-0000-0000-000000000007', '40000000-0000-0000-0000-000000000010', '10000000-0000-0000-0000-000000000001', 24, 0),
 ('62000000-0000-0000-0000-000000001392', '61000000-0000-0000-0000-000000000139', '30000000-0000-0000-0000-000000000009', '40000000-0000-0000-0000-000000000014', '10000000-0000-0000-0000-000000000001', 12, 0),
 ('62000000-0000-0000-0000-000000001371', '61000000-0000-0000-0000-000000000137', '30000000-0000-0000-0000-000000000008', '40000000-0000-0000-0000-000000000013', '10000000-0000-0000-0000-000000000001', 60, 0),
 ('62000000-0000-0000-0000-000000001281', '61000000-0000-0000-0000-000000000128', '30000000-0000-0000-0000-000000000004', '40000000-0000-0000-0000-000000000007', '10000000-0000-0000-0000-000000000001', 40, 0);

UPDATE batches b SET reserved = b.reserved + r.qty
FROM (SELECT batch_id, SUM(qty) AS qty FROM reservation_lines
      WHERE reservation_id IN ('61000000-0000-0000-0000-000000000142', '61000000-0000-0000-0000-000000000139',
                               '61000000-0000-0000-0000-000000000137', '61000000-0000-0000-0000-000000000128')
      GROUP BY batch_id) r
WHERE b.id = r.batch_id;

INSERT INTO fulfilment_order_refs (order_id, order_number, buyer_company_id, buyer_name, delivery_start, delivery_end, delivery_city, updated_at)
SELECT o.id::uuid, o.no, '00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.',
       ((v.d + o.day_off) + o.win_from) AT TIME ZONE 'Europe/Warsaw',
       ((v.d + o.day_off) + o.win_to) AT TIME ZONE 'Europe/Warsaw', 'Gdańsk', now()
FROM v903_day v, (VALUES
    ('60000000-0000-0000-0000-000000000142', 'ZAM/2026/11/0142', 1, time '12:00', time '16:00'),
    ('60000000-0000-0000-0000-000000000139', 'ZAM/2026/11/0139', 1, time '08:00', time '12:00'),
    ('60000000-0000-0000-0000-000000000137', 'ZAM/2026/11/0137', 2, time '08:00', time '12:00'),
    ('60000000-0000-0000-0000-000000000128', 'ZAM/2026/11/0128', 1, time '08:00', time '12:00')) AS o(id, no, day_off, win_from, win_to);

INSERT INTO fulfilment_orders (id, order_id, seller_company_id, reservation_id, order_number, buyer_company_id, buyer_name,
    warehouse_id, delivery_start, delivery_end, cutoff_at, delivery_city, status, wz_number, started_at, ready_at, created_at, updated_at)
SELECT ('63000000-0000-0000-0000-000000000' || right(r.order_number, 3))::uuid, r.order_id, '00000000-0000-0000-0000-000000000020',
       ('61000000-0000-0000-0000-000000000' || right(r.order_number, 3))::uuid, r.order_number, r.buyer_company_id, r.buyer_name,
       '10000000-0000-0000-0000-000000000001', r.delivery_start, r.delivery_end,
       ((r.delivery_start AT TIME ZONE 'Europe/Warsaw')::date - 1 + time '14:00') AT TIME ZONE 'Europe/Warsaw',
       r.delivery_city, s.status, s.wz,
       CASE WHEN s.status <> 'PAID' THEN now() - interval '1 day' END,
       CASE WHEN s.status = 'READY_FOR_PLANNING' THEN now() - interval '20 hours' END,
       now() - interval '1 day', now()
FROM fulfilment_order_refs r JOIN (VALUES
    ('ZAM/2026/11/0142', 'PAID', 'WZ/SZC1/2026/11/0311'),
    ('ZAM/2026/11/0139', 'PAID', 'WZ/SZC1/2026/11/0312'),
    ('ZAM/2026/11/0137', 'IN_PROCESSING', 'WZ/SZC1/2026/11/0313'),
    ('ZAM/2026/11/0128', 'READY_FOR_PLANNING', 'WZ/SZC1/2026/11/0316')) AS s(no, status, wz) ON s.no = r.order_number;

INSERT INTO fulfilment_lines (id, fulfilment_order_id, seq, reservation_line_id, offer_id, batch_id, quantity, picked, packed, fefo) VALUES
 ('64000000-0000-0000-0000-000000001421', '63000000-0000-0000-0000-000000000142', 1, '62000000-0000-0000-0000-000000001421', '30000000-0000-0000-0000-000000000008', '40000000-0000-0000-0000-000000000013', 72, 0, 0, TRUE),
 ('64000000-0000-0000-0000-000000001422', '63000000-0000-0000-0000-000000000142', 2, '62000000-0000-0000-0000-000000001422', '30000000-0000-0000-0000-000000000004', '40000000-0000-0000-0000-000000000007', 48, 0, 0, TRUE),
 ('64000000-0000-0000-0000-000000001391', '63000000-0000-0000-0000-000000000139', 1, '62000000-0000-0000-0000-000000001391', '30000000-0000-0000-0000-000000000007', '40000000-0000-0000-0000-000000000010', 24, 0, 0, TRUE),
 ('64000000-0000-0000-0000-000000001392', '63000000-0000-0000-0000-000000000139', 2, '62000000-0000-0000-0000-000000001392', '30000000-0000-0000-0000-000000000009', '40000000-0000-0000-0000-000000000014', 12, 0, 0, TRUE),
 ('64000000-0000-0000-0000-000000001371', '63000000-0000-0000-0000-000000000137', 1, '62000000-0000-0000-0000-000000001371', '30000000-0000-0000-0000-000000000008', '40000000-0000-0000-0000-000000000013', 60, 30, 0, TRUE),
 ('64000000-0000-0000-0000-000000001281', '63000000-0000-0000-0000-000000000128', 1, '62000000-0000-0000-0000-000000001281', '30000000-0000-0000-0000-000000000004', '40000000-0000-0000-0000-000000000007', 40, 40, 40, TRUE);

INSERT INTO handling_units (sscc, fulfilment_order_id, type, contents, weight_kg, created_at) VALUES
 ('059012340000041010', '63000000-0000-0000-0000-000000000128', 'EUR_PALLET', 'Taśma pakowa × 40', 35, now() - interval '21 hours');

-- ---------------------------------------------------------------- loading board SZC1 today (SCR-318 / SCR-319)
INSERT INTO dock_plans (warehouse_id, day, plan_no, confirm_by)
SELECT '10000000-0000-0000-0000-000000000001', d, '1188', (d + time '18:00') AT TIME ZONE 'Europe/Warsaw' FROM v903_day;

INSERT INTO dock_bookings (id, owner_company_id, warehouse_id, day, dock_no, start_at, end_at, document_no, status, trip_no,
    vehicle_plate, vehicle_type, driver_name, unit_count, seal_no, plan_json, documents_json)
SELECT b.id, '00000000-0000-0000-0000-000000000020', '10000000-0000-0000-0000-000000000001', v.d, b.dock,
       (v.d + b.t_from) AT TIME ZONE 'Europe/Warsaw', (v.d + b.t_to) AT TIME ZONE 'Europe/Warsaw', b.doc, b.status, b.trip,
       b.plate, b.vtype, b.driver, b.units, b.seal, b.plan, b.docs
FROM v903_day v, (VALUES
  ('TR-0412', 1, time '07:00', time '07:45', 'DST/0087', 'IN_LOADING', 'TR-0412', 'ZS 4521K', 'SEMI', 'Tomasz Mazur', 4, 'PL-2026-118842',
   '[{"stop":1},{"stop":1},{"stop":1},{"stop":2},{"stop":2},{"stop":2},{"stop":3},{"stop":3},{"stop":3},{"stop":4},null,{"stop":1},{"stop":1},{"stop":1},{"stop":2},{"stop":2},{"stop":2},{"stop":3},{"stop":3},{"stop":3},{"stop":4},{"stop":4},{"stop":1},{"stop":1,"wrongOrder":true},{"stop":1},{"stop":2},{"stop":2},{"stop":2},{"stop":3},{"stop":3},{"stop":3},{"stop":4},{"stop":4}]',
   '[{"number":"WZ/SZC1/2026/11/0311","kind":"WZ","caption":"ZAM/2026/11/0142","status":"READY"},{"number":"CMR/2026/11/0412","kind":"CMR","caption":"","status":"TO_SIGN"},{"number":"LP/2026/11/0087","kind":"PACKING_LIST","caption":"","status":"READY"}]'),
  ('TR-0413', 1, time '09:30', time '10:00', 'DST/0091', 'CONFIRMED', 'TR-0413', 'WGM 2210P', 'TRUCK', 'Krzysztof Lis', 3, NULL,
   '[{"stop":2},{"stop":2},{"stop":1},null,null,null,null,null,null,null,null,null,null,null,null,null]',
   '[{"number":"WZ/SZC1/2026/11/0316","kind":"WZ","caption":"ZAM/2026/11/0128","status":"READY"},{"number":"CMR/2026/11/0413","kind":"CMR","caption":"","status":"TO_SIGN"}]'),
  ('TR-0414', 2, time '11:00', time '11:30', 'DST/0093', 'PROPOSED', 'TR-0414', 'PO 7731C', 'TRUCK', 'Adam Nowicki', 2, NULL,
   '[{"stop":1},{"stop":1},null,null,null,null,null,null,null,null,null,null,null,null,null,null]',
   '[{"number":"WZ/SZC1/2026/11/0317","kind":"WZ","caption":"ZAM/2026/11/0126","status":"READY"},{"number":"CMR/2026/11/0414","kind":"CMR","caption":"","status":"TO_SIGN"}]'),
  ('TR-0415', 4, time '15:00', time '15:30', 'DST/0101', 'PROPOSED', 'TR-0415', 'KR 9902A', 'VAN', 'Ewa Duda', 1, NULL,
   '[{"stop":1},null,null,null,null,null]',
   '[{"number":"WZ/SZC1/2026/11/0318","kind":"WZ","caption":"ZAM/2026/11/0115","status":"READY"}]'),
  ('bk-wz-0188', 1, time '06:00', time '06:45', 'WZ/0188', 'LOADED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  ('bk-dst-0079', 2, time '07:00', time '07:30', 'DST/0079', 'SHORT_LOADED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  ('bk-pz-0031', 2, time '13:00', time '14:00', 'PZ/0031', 'CONFIRMED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  ('bk-anul', 3, time '06:30', time '07:00', 'DST/0084', 'CANCELLED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  ('bk-dst-0095', 3, time '10:00', time '11:30', 'DST/0095', 'CONFIRMED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL),
  ('bk-pz-0033', 4, time '08:00', time '09:30', 'PZ/0033', 'IN_LOADING', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL)
) AS b(id, dock, t_from, t_to, doc, status, trip, plate, vtype, driver, units, seal, plan, docs);

INSERT INTO dock_units (id, booking_id, seq, sscc, label, stop, weight_kg, scanned, scanned_at) VALUES
 ('65000000-0000-0000-0000-000000041201', 'TR-0412', 1, '00590771200000042127', 'Paleta 1', 3, 248, TRUE, now() - interval '30 minutes'),
 ('65000000-0000-0000-0000-000000041202', 'TR-0412', 2, '00590771200000099990', 'Paleta 2', 3, 238, TRUE, now() - interval '25 minutes'),
 ('65000000-0000-0000-0000-000000041203', 'TR-0412', 3, '00590771200000042141', 'Paleta 3', 2, 205, FALSE, NULL),
 ('65000000-0000-0000-0000-000000041204', 'TR-0412', 4, '00590771200000042158', 'Paleta 4', 1, 190, FALSE, NULL),
 ('65000000-0000-0000-0000-000000041301', 'TR-0413', 1, '00590771200000043018', 'Paleta 1', 2, 210, FALSE, NULL),
 ('65000000-0000-0000-0000-000000041302', 'TR-0413', 2, '00590771200000043025', 'Paleta 2', 2, 196, FALSE, NULL),
 ('65000000-0000-0000-0000-000000041303', 'TR-0413', 3, '00590771200000043032', 'Paleta 3', 1, 240, FALSE, NULL),
 ('65000000-0000-0000-0000-000000041401', 'TR-0414', 1, '00590771200000044015', 'Paleta 1', 1, 262, FALSE, NULL),
 ('65000000-0000-0000-0000-000000041402', 'TR-0414', 2, '00590771200000044022', 'Paleta 2', 1, 224, FALSE, NULL),
 ('65000000-0000-0000-0000-000000041501', 'TR-0415', 1, '00590771200000045012', 'Paleta 1', 1, 118, FALSE, NULL);

INSERT INTO dock_foreign_scans (id, booking_id, sscc, code, stop, scanned_at) VALUES
 ('66000000-0000-0000-0000-000000041201', 'TR-0412', '00590771200000042134', 'HU_UNKNOWN', NULL, now() - interval '20 minutes');
