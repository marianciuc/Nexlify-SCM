-- Dev-only (profile local): align saga/fulfilment demo rows with the orders lane seed
-- (backend/orders/src/main/resources/db/seed/R__local_seed_orders.sql, ids 00000000-0000-0000-00a0-…).
-- 1) The V903 picking queue used order ids (6000…) unknown to orders → removed, reserved stock given back.
-- 2) Reservations for orders the orders seed has in reservation-holding states:
--    ZAM/2026/11/0004 IN_PROCESSING (Mega-Trade, GDY1)   → CONFIRMED + picking in progress
--    ZAM/2026/11/0005 AWAITING_PAYMENT (Agro-Pol, STG1)  → ACTIVE soft reservation
--    ZAM/2026/11/0010 AWAITING_PAYMENT (Agro-Pol, STG1)  → ACTIVE soft reservation (buyer Mega-Trade)
--    ZAM/2026/11/0003 SHIPPED (Agro-Pol, STG1)           → CONSUMED + WZ movement (traceability order → batch)

-- ---------------------------------------------------------------- 1) phantom orders out
UPDATE batches b SET reserved = GREATEST(0, b.reserved - r.qty)
FROM (SELECT l.batch_id, SUM(l.qty - l.consumed_qty) AS qty
      FROM reservation_lines l JOIN reservations res ON res.id = l.reservation_id
      WHERE res.order_id::text LIKE '60000000-0000-0000-0000-%' AND res.status IN ('ACTIVE', 'CONFIRMED')
      GROUP BY l.batch_id) r
WHERE b.id = r.batch_id;
DELETE FROM handling_units WHERE fulfilment_order_id IN (SELECT id FROM fulfilment_orders WHERE order_id::text LIKE '60000000-0000-0000-0000-%');
DELETE FROM fulfilment_lines WHERE fulfilment_order_id IN (SELECT id FROM fulfilment_orders WHERE order_id::text LIKE '60000000-0000-0000-0000-%');
DELETE FROM fulfilment_orders WHERE order_id::text LIKE '60000000-0000-0000-0000-%';
DELETE FROM fulfilment_order_refs WHERE order_id::text LIKE '60000000-0000-0000-0000-%';
DELETE FROM reservation_lines WHERE reservation_id IN (SELECT id FROM reservations WHERE order_id::text LIKE '60000000-0000-0000-0000-%');
DELETE FROM reservations WHERE order_id::text LIKE '60000000-0000-0000-0000-%';

-- ---------------------------------------------------------------- 2) reservations keyed by the orders seed
INSERT INTO reservations (id, order_id, order_number, buyer_company_id, seller_company_id, status, expires_at, created_at, updated_at) VALUES
 ('61000000-0000-0000-0000-000000000004', '00000000-0000-0000-00a0-000000000004', 'ZAM/2026/11/0004', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000030', 'CONFIRMED', NULL, now() - interval '3 days', now() - interval '2 days'),
 ('61000000-0000-0000-0000-000000000005', '00000000-0000-0000-00a0-000000000005', 'ZAM/2026/11/0005', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'ACTIVE', now() + interval '47 hours', now() - interval '1 day', now() - interval '1 day'),
 ('61000000-0000-0000-0000-000000000010', '00000000-0000-0000-00a0-000000000010', 'ZAM/2026/11/0010', '00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000020', 'ACTIVE', now() + interval '47 hours', now() - interval '1 day', now() - interval '1 day'),
 ('61000000-0000-0000-0000-000000000003', '00000000-0000-0000-00a0-000000000003', 'ZAM/2026/11/0003', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'CONSUMED', NULL, now() - interval '4 days', now() - interval '1 day');

INSERT INTO reservation_lines (id, reservation_id, offer_id, batch_id, warehouse_id, qty, consumed_qty) VALUES
 ('62000000-0000-0000-0000-000000000041', '61000000-0000-0000-0000-000000000004', '00000000-0000-0000-0001-000000000003', '40000000-0000-0000-0000-000000000953', '00000000-0000-0000-0002-000000000030', 24, 0),
 ('62000000-0000-0000-0000-000000000042', '61000000-0000-0000-0000-000000000004', '00000000-0000-0000-0001-000000000004', '40000000-0000-0000-0000-000000000954', '00000000-0000-0000-0002-000000000030', 30, 0),
 ('62000000-0000-0000-0000-000000000051', '61000000-0000-0000-0000-000000000005', '00000000-0000-0000-0001-000000000001', '40000000-0000-0000-0000-000000000951', '00000000-0000-0000-0002-000000000020', 10, 0),
 ('62000000-0000-0000-0000-000000000101', '61000000-0000-0000-0000-000000000010', '00000000-0000-0000-0001-000000000002', '40000000-0000-0000-0000-000000000952', '00000000-0000-0000-0002-000000000020', 30, 0),
 ('62000000-0000-0000-0000-000000000031', '61000000-0000-0000-0000-000000000003', '00000000-0000-0000-0001-000000000002', '40000000-0000-0000-0000-000000000952', '00000000-0000-0000-0002-000000000020', 50, 50);

UPDATE batches SET reserved = reserved + 24 WHERE id = '40000000-0000-0000-0000-000000000953';
UPDATE batches SET reserved = reserved + 30 WHERE id = '40000000-0000-0000-0000-000000000954';
UPDATE batches SET reserved = reserved + 10 WHERE id = '40000000-0000-0000-0000-000000000951';
UPDATE batches SET reserved = reserved + 30 WHERE id = '40000000-0000-0000-0000-000000000952';

-- Shipped order: its WZ is already on the batch card of the pasza batch (two-way traceability).
INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, target, target_short, order_id, order_no,
                             buyer_company_id, buyer_name, delivered, quantity, balance_after, unit_cost)
VALUES ('65000000-0000-0000-0000-000000000003', '40000000-0000-0000-0000-000000000952', now() - interval '1 day',
        'WZ/STG1/2026/11/0003', 'WZ', 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk', '00000000-0000-0000-00a0-000000000003',
        'ZAM/2026/11/0003', '00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.', FALSE, -50, 510, 47.1000);

-- ---------------------------------------------------------------- picking queue of Mega-Trade GDY1: ZAM/2026/11/0004
INSERT INTO fulfilment_order_refs (order_id, order_number, buyer_company_id, buyer_name, delivery_start, delivery_end, delivery_city, updated_at)
VALUES ('00000000-0000-0000-00a0-000000000004', 'ZAM/2026/11/0004', '00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.',
        ((now() AT TIME ZONE 'Europe/Warsaw')::date + 1 + time '08:00') AT TIME ZONE 'Europe/Warsaw',
        ((now() AT TIME ZONE 'Europe/Warsaw')::date + 1 + time '12:00') AT TIME ZONE 'Europe/Warsaw', 'Gdańsk', now());

INSERT INTO fulfilment_orders (id, order_id, seller_company_id, reservation_id, order_number, buyer_company_id, buyer_name,
    warehouse_id, delivery_start, delivery_end, cutoff_at, delivery_city, status, wz_number, started_at, created_at, updated_at)
SELECT '63000000-0000-0000-0000-000000000004', r.order_id, '00000000-0000-0000-0000-000000000030', '61000000-0000-0000-0000-000000000004',
       r.order_number, r.buyer_company_id, r.buyer_name, '00000000-0000-0000-0002-000000000030', r.delivery_start, r.delivery_end,
       ((now() AT TIME ZONE 'Europe/Warsaw')::date + time '14:00') AT TIME ZONE 'Europe/Warsaw', r.delivery_city,
       'IN_PROCESSING', 'WZ/GDY1/2026/11/0004', now() - interval '2 hours', now() - interval '2 days', now()
FROM fulfilment_order_refs r WHERE r.order_id = '00000000-0000-0000-00a0-000000000004';

INSERT INTO fulfilment_lines (id, fulfilment_order_id, seq, reservation_line_id, offer_id, batch_id, quantity, picked, packed, fefo) VALUES
 ('64000000-0000-0000-0000-000000000041', '63000000-0000-0000-0000-000000000004', 1, '62000000-0000-0000-0000-000000000041', '00000000-0000-0000-0001-000000000003', '40000000-0000-0000-0000-000000000953', 24, 24, 0, TRUE),
 ('64000000-0000-0000-0000-000000000042', '63000000-0000-0000-0000-000000000004', 2, '62000000-0000-0000-0000-000000000042', '00000000-0000-0000-0001-000000000004', '40000000-0000-0000-0000-000000000954', 30, 0, 0, TRUE);
