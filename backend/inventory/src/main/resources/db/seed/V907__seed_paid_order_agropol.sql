-- Dev-only (profile local): a PAID order of seller Agro-Pol so the warehouse picking queue (SCR-311) is not empty.
-- Same ids as the orders seed (ZAM/2026/11/0011, …00a0-000000000011), the billing seed (paid FV) and the logistic
-- seed (shipment DST/2026/11/0111 AWAITING_READINESS → READY_FOR_PLANNING on ShipmentReady).
INSERT INTO reservations (id, order_id, order_number, buyer_company_id, seller_company_id, status, expires_at, created_at, updated_at) VALUES
 ('61000000-0000-0000-0000-000000000011', '00000000-0000-0000-00a0-000000000011', 'ZAM/2026/11/0011', '00000000-0000-0000-0000-000000000010',
  '00000000-0000-0000-0000-000000000020', 'CONFIRMED', NULL, now() - interval '5 hours', now() - interval '3 hours');

INSERT INTO reservation_lines (id, reservation_id, offer_id, batch_id, warehouse_id, qty, consumed_qty) VALUES
 ('62000000-0000-0000-0000-000000000111', '61000000-0000-0000-0000-000000000011', '00000000-0000-0000-0001-000000000001',
  '40000000-0000-0000-0000-000000000951', '00000000-0000-0000-0002-000000000020', 20, 0);

UPDATE batches SET reserved = reserved + 20 WHERE id = '40000000-0000-0000-0000-000000000951';

INSERT INTO fulfilment_order_refs (order_id, order_number, buyer_company_id, buyer_name, delivery_start, delivery_end, delivery_city, updated_at)
VALUES ('00000000-0000-0000-00a0-000000000011', 'ZAM/2026/11/0011', '00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.',
        ((now() AT TIME ZONE 'Europe/Warsaw')::date + 1 + time '08:00') AT TIME ZONE 'Europe/Warsaw',
        ((now() AT TIME ZONE 'Europe/Warsaw')::date + 1 + time '14:00') AT TIME ZONE 'Europe/Warsaw', 'Gdynia', now())
ON CONFLICT DO NOTHING;

INSERT INTO fulfilment_orders (id, order_id, seller_company_id, reservation_id, order_number, buyer_company_id, buyer_name,
    warehouse_id, delivery_start, delivery_end, cutoff_at, delivery_city, status, wz_number, started_at, created_at, updated_at)
SELECT '63000000-0000-0000-0000-000000000011', r.order_id, '00000000-0000-0000-0000-000000000020', '61000000-0000-0000-0000-000000000011',
       r.order_number, r.buyer_company_id, r.buyer_name, '00000000-0000-0000-0002-000000000020', r.delivery_start, r.delivery_end,
       ((now() AT TIME ZONE 'Europe/Warsaw')::date + time '15:00') AT TIME ZONE 'Europe/Warsaw', r.delivery_city,
       'PAID', NULL, NULL, now() - interval '3 hours', now() - interval '3 hours'
FROM fulfilment_order_refs r WHERE r.order_id = '00000000-0000-0000-00a0-000000000011';

INSERT INTO fulfilment_lines (id, fulfilment_order_id, seq, reservation_line_id, offer_id, batch_id, quantity, picked, packed, fefo) VALUES
 ('64000000-0000-0000-0000-000000000111', '63000000-0000-0000-0000-000000000011', 1, '62000000-0000-0000-0000-000000000111',
  '00000000-0000-0000-0001-000000000001', '40000000-0000-0000-0000-000000000951', 20, 0, 0, TRUE);
