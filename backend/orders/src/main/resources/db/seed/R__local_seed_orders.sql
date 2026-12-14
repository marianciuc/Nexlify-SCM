-- Dev-only demo data (profile `local`): orders of buyer Hurtownia Bałtyk (…010) from Agro-Pol (…020) and
-- Mega-Trade (…030) in every interesting state. Repeatable + idempotent (ON CONFLICT DO NOTHING).
-- Generated; offer ids 00000000-0000-0000-0001-00000000000{1..4} are the demo offers expected in inventory.

INSERT INTO orders.company_directory (company_id, name, legal_name, nip, city, address, status) VALUES
  ('00000000-0000-0000-0000-000000000001', 'Nexlify Platform sp. z o.o.', 'Nexlify Platform sp. z o.o.', '5252812355', 'Szczecin', 'ul. Wały Chrobrego 1', 'VERIFIED'),
  ('00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'Gdańsk', 'ul. Długie Pobrzeże 12', 'VERIFIED'),
  ('00000000-0000-0000-0000-000000000020', 'Agro-Pol S.A.', 'Agro-Pol S.A.', '7122903451', 'Szczecin', 'ul. Rolnicza 7', 'VERIFIED'),
  ('00000000-0000-0000-0000-000000000030', 'Mega-Trade sp. z o.o.', 'Mega-Trade sp. z o.o.', '7781405674', 'Poznań', 'ul. Głogowska 210', 'VERIFIED')
ON CONFLICT (company_id) DO NOTHING;

INSERT INTO orders.company_risk (company_id, tier, score, age_days, computed_at) VALUES
  ('00000000-0000-0000-0000-000000000010', 'B', 68, 400, now()), ('00000000-0000-0000-0000-000000000030', 'A', 81, 900, now())
ON CONFLICT (company_id) DO NOTHING;

INSERT INTO orders.checkout_groups (id, buyer_company_id, created_by_user_id, idempotency_key, request_hash, created_at) VALUES
  ('00000000-0000-0000-00a9-000000000001', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '12 days'),
  ('00000000-0000-0000-00a9-000000000002', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '6 days'),
  ('00000000-0000-0000-00a9-000000000003', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '4 days'),
  ('00000000-0000-0000-00a9-000000000004', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '3 days'),
  ('00000000-0000-0000-00a9-000000000005', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '1 days'),
  ('00000000-0000-0000-00a9-000000000006', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '1 days'),
  ('00000000-0000-0000-00a9-000000000007', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '8 days'),
  ('00000000-0000-0000-00a9-000000000008', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '7 days'),
  ('00000000-0000-0000-00a9-000000000009', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '0 days'),
  ('00000000-0000-0000-00a9-000000000010', '00000000-0000-0000-0000-000000000030', NULL, NULL, 'seed', now() - interval '1 days')
ON CONFLICT (id) DO NOTHING;

INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000001', 'ZAM/2026/11/0001', '00000000-0000-0000-00a9-000000000001', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'purchaser@baltyk.pl', 'CHECKOUT', 'COMPLETED',
  4850.00, 1252.64, 596.27, 6698.91, 6698.91, 145.50, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '12 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '12 days') + interval '2 days 12 hours', 'FALLBACK', 'Agro-Pol S.A.',
  'Szczecin', '7122903451', 82, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '12 days' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '12 days', now() - interval '10 days', now() - interval '7 days', true, true)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000101', '00000000-0000-0000-00a0-000000000001', 1, '00000000-0000-0000-0001-000000000001', 'mp-npk-25', 'Nawóz NPK 15-15-15 25 kg', '5901234000017', 40, 'worek', 89.00, 'cennik', 23, 3560.00, 818.80, 3, 106.80, 62.00) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000101', '00000000-0000-0000-00a0-000000000001', '00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0001-000000000001', 'P/2026/10/011', 40, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000102', '00000000-0000-0000-00a0-000000000001', 2, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30', 'Pasza dla bydła 30 kg', '5901234000024', 20, 'worek', 64.50, 'cennik', 23, 1290.00, 296.70, 3, 38.70, 47.10) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000102', '00000000-0000-0000-00a0-000000000001', '00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0001-000000000002', 'P/2026/10/012', 20, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000100', '00000000-0000-0000-00a0-000000000001', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '12 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000101', '00000000-0000-0000-00a0-000000000001', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '12 days' + interval '2 hours'),
  ('00000000-0000-0000-00a3-000000000102', '00000000-0000-0000-00a0-000000000001', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '12 days' + interval '4 hours'),
  ('00000000-0000-0000-00a3-000000000103', '00000000-0000-0000-00a0-000000000001', 'AWAITING_PAYMENT', 'PAID', 'SYSTEM', 'karta (Stripe)', NULL, now() - interval '12 days' + interval '6 hours'),
  ('00000000-0000-0000-00a3-000000000104', '00000000-0000-0000-00a0-000000000001', 'PAID', 'IN_PROCESSING', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '12 days' + interval '8 hours'),
  ('00000000-0000-0000-00a3-000000000105', '00000000-0000-0000-00a0-000000000001', 'IN_PROCESSING', 'SHIPPED', 'SYSTEM', 'kurs TR-0401', NULL, now() - interval '12 days' + interval '10 hours'),
  ('00000000-0000-0000-00a3-000000000106', '00000000-0000-0000-00a0-000000000001', 'SHIPPED', 'DELIVERED', 'SYSTEM', '', NULL, now() - interval '10 days'),
  ('00000000-0000-0000-00a3-000000000107', '00000000-0000-0000-00a0-000000000001', 'DELIVERED', 'COMPLETED', 'SYSTEM', '', NULL, now() - interval '7 days')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000001', 'DONE', NULL, 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000101', '00000000-0000-0000-00a0-000000000001', 'FV/AGR/2026/11/0001', 'GOODS', 5965.50, 5965.50, 'PAID', now() - interval '12 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000102', '00000000-0000-0000-00a0-000000000001', 'FV/NXL/2026/11/0001', 'TRANSPORT', 733.41, 733.41, 'PAID', now() - interval '12 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.order_shipments (shipment_id, order_id, shipment_number, warehouse_id, status, trip_number, driver_name, picked_up_at, delivered_at, in_full, within_window, received_by, pod_id) VALUES
  ('00000000-0000-0000-00a5-000000000001', '00000000-0000-0000-00a0-000000000001', 'DST/2026/11/0001', '00000000-0000-0000-0002-000000000020', 'DELIVERED', 'TR-0401', 'Damian Wilk', now() - interval '9 days', now() - interval '10 days', true, true, 'Jan Kowalski', 'POD-0001') ON CONFLICT (shipment_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000002', 'ZAM/2026/11/0002', '00000000-0000-0000-00a9-000000000002', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000030', 'purchaser@baltyk.pl', 'CHECKOUT', 'DELIVERED',
  2520.00, 621.00, 180.00, 3321.00, 3321.00, 75.60, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '6 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '6 days') + interval '2 days 12 hours', 'FALLBACK', 'Mega-Trade sp. z o.o.',
  'Poznań', '7781405674', 74, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '6 days' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '6 days', now() - interval '4 days', NULL, true, true)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000201', '00000000-0000-0000-00a0-000000000002', 1, '00000000-0000-0000-0001-000000000003', 'mp-folia-23', 'Folia stretch 23 µm 1,5 kg', '5901234000031', 60, 'rolka', 42.00, 'prog', 23, 2520.00, 579.60, 3, 75.60, 31.40) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000201', '00000000-0000-0000-00a0-000000000002', '00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0001-000000000003', 'P/2026/10/021', 60, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000200', '00000000-0000-0000-00a0-000000000002', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '6 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000201', '00000000-0000-0000-00a0-000000000002', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '6 days' + interval '2 hours'),
  ('00000000-0000-0000-00a3-000000000202', '00000000-0000-0000-00a0-000000000002', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Mega-Trade', NULL, now() - interval '6 days' + interval '4 hours'),
  ('00000000-0000-0000-00a3-000000000203', '00000000-0000-0000-00a0-000000000002', 'AWAITING_PAYMENT', 'PAID', 'SYSTEM', 'karta (Stripe)', NULL, now() - interval '6 days' + interval '6 hours'),
  ('00000000-0000-0000-00a3-000000000204', '00000000-0000-0000-00a0-000000000002', 'PAID', 'IN_PROCESSING', 'SYSTEM', 'Mega-Trade', NULL, now() - interval '6 days' + interval '8 hours'),
  ('00000000-0000-0000-00a3-000000000205', '00000000-0000-0000-00a0-000000000002', 'IN_PROCESSING', 'SHIPPED', 'SYSTEM', 'kurs TR-0402', NULL, now() - interval '6 days' + interval '10 hours'),
  ('00000000-0000-0000-00a3-000000000206', '00000000-0000-0000-00a0-000000000002', 'SHIPPED', 'DELIVERED', 'SYSTEM', '', NULL, now() - interval '4 days')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000002', 'CLOSING', now() + interval '48 hours', 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000201', '00000000-0000-0000-00a0-000000000002', 'FV/MGT/2026/11/0002', 'GOODS', 3099.60, 3099.60, 'PAID', now() - interval '6 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000202', '00000000-0000-0000-00a0-000000000002', 'FV/NXL/2026/11/0002', 'TRANSPORT', 221.40, 221.40, 'PAID', now() - interval '6 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.order_shipments (shipment_id, order_id, shipment_number, warehouse_id, status, trip_number, driver_name, picked_up_at, delivered_at, in_full, within_window, received_by, pod_id) VALUES
  ('00000000-0000-0000-00a5-000000000002', '00000000-0000-0000-00a0-000000000002', 'DST/2026/11/0002', '00000000-0000-0000-0002-000000000030', 'DELIVERED', 'TR-0402', 'Damian Wilk', now() - interval '3 days', now() - interval '4 days', true, true, 'Jan Kowalski', 'POD-0002') ON CONFLICT (shipment_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000003', 'ZAM/2026/11/0003', '00000000-0000-0000-00a9-000000000003', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'purchaser@baltyk.pl', 'CHECKOUT', 'SHIPPED',
  3225.00, 838.35, 420.00, 4483.35, 4483.35, 96.75, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '4 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '4 days') + interval '2 days 12 hours', 'FALLBACK', 'Agro-Pol S.A.',
  'Szczecin', '7122903451', 82, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '4 days' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '4 days', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000301', '00000000-0000-0000-00a0-000000000003', 1, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30', 'Pasza dla bydła 30 kg', '5901234000024', 50, 'worek', 64.50, 'prog', 23, 3225.00, 741.75, 3, 96.75, 47.10) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000301', '00000000-0000-0000-00a0-000000000003', '00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0001-000000000002', 'P/2026/10/031', 50, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000300', '00000000-0000-0000-00a0-000000000003', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '4 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000301', '00000000-0000-0000-00a0-000000000003', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '4 days' + interval '2 hours'),
  ('00000000-0000-0000-00a3-000000000302', '00000000-0000-0000-00a0-000000000003', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '4 days' + interval '4 hours'),
  ('00000000-0000-0000-00a3-000000000303', '00000000-0000-0000-00a0-000000000003', 'AWAITING_PAYMENT', 'PAID', 'SYSTEM', 'karta (Stripe)', NULL, now() - interval '4 days' + interval '6 hours'),
  ('00000000-0000-0000-00a3-000000000304', '00000000-0000-0000-00a0-000000000003', 'PAID', 'IN_PROCESSING', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '4 days' + interval '8 hours'),
  ('00000000-0000-0000-00a3-000000000305', '00000000-0000-0000-00a0-000000000003', 'IN_PROCESSING', 'SHIPPED', 'SYSTEM', 'kurs TR-0403', NULL, now() - interval '4 days' + interval '10 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000003', 'IN_DELIVERY', NULL, 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000301', '00000000-0000-0000-00a0-000000000003', 'FV/AGR/2026/11/0003', 'GOODS', 3966.75, 3966.75, 'PAID', now() - interval '4 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000302', '00000000-0000-0000-00a0-000000000003', 'FV/NXL/2026/11/0003', 'TRANSPORT', 516.60, 516.60, 'PAID', now() - interval '4 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.order_shipments (shipment_id, order_id, shipment_number, warehouse_id, status, trip_number, driver_name, picked_up_at, delivered_at, in_full, within_window, received_by, pod_id) VALUES
  ('00000000-0000-0000-00a5-000000000003', '00000000-0000-0000-00a0-000000000003', 'DST/2026/11/0003', '00000000-0000-0000-0002-000000000020', 'PICKED_UP', 'TR-0403', 'Damian Wilk', now() - interval '1 days', NULL, NULL, NULL, NULL, NULL) ON CONFLICT (shipment_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000004', 'ZAM/2026/11/0004', '00000000-0000-0000-00a9-000000000004', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000030', 'purchaser@baltyk.pl', 'CHECKOUT', 'IN_PROCESSING',
  2658.00, 666.54, 240.00, 3564.54, 3564.54, 79.74, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '3 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '3 days') + interval '2 days 12 hours', 'FALLBACK', 'Mega-Trade sp. z o.o.',
  'Poznań', '7781405674', 74, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '3 days' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '3 days', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000401', '00000000-0000-0000-00a0-000000000004', 1, '00000000-0000-0000-0001-000000000003', 'mp-folia-23', 'Folia stretch 23 µm 1,5 kg', '5901234000031', 24, 'rolka', 42.00, 'cennik', 23, 1008.00, 231.84, 3, 30.24, 31.40) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000401', '00000000-0000-0000-00a0-000000000004', '00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0001-000000000003', 'P/2026/10/041', 24, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000402', '00000000-0000-0000-00a0-000000000004', 2, '00000000-0000-0000-0001-000000000004', 'mp-paleta-eur', 'Paleta EUR 1200×800', '5901234000048', 30, 'szt.', 55.00, 'cennik', 23, 1650.00, 379.50, 3, 49.50, 41.00) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000402', '00000000-0000-0000-00a0-000000000004', '00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0001-000000000004', 'P/2026/10/042', 30, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000400', '00000000-0000-0000-00a0-000000000004', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '3 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000401', '00000000-0000-0000-00a0-000000000004', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '3 days' + interval '2 hours'),
  ('00000000-0000-0000-00a3-000000000402', '00000000-0000-0000-00a0-000000000004', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Mega-Trade', NULL, now() - interval '3 days' + interval '4 hours'),
  ('00000000-0000-0000-00a3-000000000403', '00000000-0000-0000-00a0-000000000004', 'AWAITING_PAYMENT', 'PAID', 'SYSTEM', 'karta (Stripe)', NULL, now() - interval '3 days' + interval '6 hours'),
  ('00000000-0000-0000-00a3-000000000404', '00000000-0000-0000-00a0-000000000004', 'PAID', 'IN_PROCESSING', 'SYSTEM', 'Mega-Trade', NULL, now() - interval '3 days' + interval '8 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000004', 'FULFILLING', NULL, 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000401', '00000000-0000-0000-00a0-000000000004', 'FV/MGT/2026/11/0004', 'GOODS', 3269.34, 3269.34, 'PAID', now() - interval '3 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000402', '00000000-0000-0000-00a0-000000000004', 'FV/NXL/2026/11/0004', 'TRANSPORT', 295.20, 295.20, 'PAID', now() - interval '3 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.order_shipments (shipment_id, order_id, shipment_number, warehouse_id, status, trip_number, driver_name, picked_up_at, delivered_at, in_full, within_window, received_by, pod_id) VALUES
  ('00000000-0000-0000-00a5-000000000004', '00000000-0000-0000-00a0-000000000004', 'DST/2026/11/0004', '00000000-0000-0000-0002-000000000030', 'PLANNED', 'TR-0404', 'Damian Wilk', NULL, NULL, NULL, NULL, NULL, NULL) ON CONFLICT (shipment_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000005', 'ZAM/2026/11/0005', '00000000-0000-0000-00a9-000000000005', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'purchaser@baltyk.pl', 'CHECKOUT', 'AWAITING_PAYMENT',
  890.00, 341.84, 596.27, 1828.11, 0, 26.70, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '1 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '1 days') + interval '2 days 12 hours', 'FALLBACK', 'Agro-Pol S.A.',
  'Szczecin', '7122903451', 82, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '2 hours' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '1 days', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000501', '00000000-0000-0000-00a0-000000000005', 1, '00000000-0000-0000-0001-000000000001', 'mp-npk-25', 'Nawóz NPK 15-15-15 25 kg', '5901234000017', 10, 'worek', 89.00, 'cennik', 23, 890.00, 204.70, 3, 26.70, 62.00) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000501', '00000000-0000-0000-00a0-000000000005', '00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0001-000000000001', 'P/2026/10/051', 10, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000500', '00000000-0000-0000-00a0-000000000005', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '1 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000501', '00000000-0000-0000-00a0-000000000005', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '1 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000502', '00000000-0000-0000-00a0-000000000005', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '1 days' + interval '0 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000005', 'AWAITING_PAYMENT', now() + interval '40 hours', 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000501', '00000000-0000-0000-00a0-000000000005', 'FV/AGR/2026/11/0005', 'GOODS', 1094.70, 0, 'ISSUED', now() - interval '1 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000502', '00000000-0000-0000-00a0-000000000005', 'FV/NXL/2026/11/0005', 'TRANSPORT', 733.41, 0, 'ISSUED', now() - interval '1 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000006', 'ZAM/2026/11/0006', '00000000-0000-0000-00a9-000000000006', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000030', 'purchaser@baltyk.pl', 'CHECKOUT', 'PAYMENT_FAILED',
  1100.00, 294.40, 180.00, 1574.40, 0, 33.00, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '1 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '1 days') + interval '2 days 12 hours', 'FALLBACK', 'Mega-Trade sp. z o.o.',
  'Poznań', '7781405674', 74, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '1 days' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, 'Karta odrzucona przez bank',
  now() - interval '1 days', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000601', '00000000-0000-0000-00a0-000000000006', 1, '00000000-0000-0000-0001-000000000004', 'mp-paleta-eur', 'Paleta EUR 1200×800', '5901234000048', 20, 'szt.', 55.00, 'cennik', 23, 1100.00, 253.00, 3, 33.00, 41.00) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000601', '00000000-0000-0000-00a0-000000000006', '00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0001-000000000004', 'P/2026/10/061', 20, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000600', '00000000-0000-0000-00a0-000000000006', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '1 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000601', '00000000-0000-0000-00a0-000000000006', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '1 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000602', '00000000-0000-0000-00a0-000000000006', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Mega-Trade', NULL, now() - interval '1 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000603', '00000000-0000-0000-00a0-000000000006', 'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'SYSTEM', 'Karta odrzucona przez bank', NULL, now() - interval '1 days' + interval '0 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000006', 'AWAITING_PAYMENT', now() + interval '40 hours', 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000601', '00000000-0000-0000-00a0-000000000006', 'FV/MGT/2026/11/0006', 'GOODS', 1353.00, 0, 'ISSUED', now() - interval '1 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000602', '00000000-0000-0000-00a0-000000000006', 'FV/NXL/2026/11/0006', 'TRANSPORT', 221.40, 0, 'ISSUED', now() - interval '1 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000007', 'ZAM/2026/11/0007', '00000000-0000-0000-00a9-000000000007', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'purchaser@baltyk.pl', 'CHECKOUT', 'CANCELLED',
  645.00, 285.49, 596.27, 1526.76, 0, 19.35, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '8 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '8 days') + interval '2 days 12 hours', 'FALLBACK', 'Agro-Pol S.A.',
  'Szczecin', '7122903451', 82, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '8 days' + interval '48 hours', 'B', false, 'demandChanged', 'Zmiana zapotrzebowania', 'BUYER', now() - interval '7 days', NULL,
  now() - interval '8 days', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000701', '00000000-0000-0000-00a0-000000000007', 1, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30', 'Pasza dla bydła 30 kg', '5901234000024', 10, 'worek', 64.50, 'cennik', 23, 645.00, 148.35, 3, 19.35, 47.10) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000701', '00000000-0000-0000-00a0-000000000007', '00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0001-000000000002', 'P/2026/10/071', 10, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000700', '00000000-0000-0000-00a0-000000000007', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '8 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000701', '00000000-0000-0000-00a0-000000000007', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '8 days' + interval '2 hours'),
  ('00000000-0000-0000-00a3-000000000702', '00000000-0000-0000-00a0-000000000007', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '8 days' + interval '4 hours'),
  ('00000000-0000-0000-00a3-000000000703', '00000000-0000-0000-00a0-000000000007', 'AWAITING_PAYMENT', 'CANCELLED', 'SYSTEM', '', NULL, now() - interval '7 days')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000007', 'DONE', NULL, 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000701', '00000000-0000-0000-00a0-000000000007', 'FV/AGR/2026/11/0007', 'GOODS', 793.35, 0, 'CANCELLED', now() - interval '8 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000702', '00000000-0000-0000-00a0-000000000007', 'FV/NXL/2026/11/0007', 'TRANSPORT', 733.41, 0, 'CANCELLED', now() - interval '8 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000008', 'ZAM/2026/11/0008', '00000000-0000-0000-00a9-000000000008', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000030', 'purchaser@baltyk.pl', 'CHECKOUT', 'DISPUTED',
  2230.00, 568.10, 240.00, 3038.10, 3038.10, 66.90, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '7 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '7 days') + interval '2 days 12 hours', 'FALLBACK', 'Mega-Trade sp. z o.o.',
  'Poznań', '7781405674', 74, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '7 days' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '7 days', now() - interval '5 days', NULL, false, true)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000801', '00000000-0000-0000-00a0-000000000008', 1, '00000000-0000-0000-0001-000000000003', 'mp-folia-23', 'Folia stretch 23 µm 1,5 kg', '5901234000031', 40, 'rolka', 42.00, 'cennik', 23, 1680.00, 386.40, 3, 50.40, 31.40) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000801', '00000000-0000-0000-00a0-000000000008', '00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0001-000000000003', 'P/2026/10/081', 40, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000802', '00000000-0000-0000-00a0-000000000008', 2, '00000000-0000-0000-0001-000000000004', 'mp-paleta-eur', 'Paleta EUR 1200×800', '5901234000048', 10, 'szt.', 55.00, 'cennik', 23, 550.00, 126.50, 3, 16.50, 41.00) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000000802', '00000000-0000-0000-00a0-000000000008', '00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0001-000000000004', 'P/2026/10/082', 10, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000800', '00000000-0000-0000-00a0-000000000008', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '7 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000000801', '00000000-0000-0000-00a0-000000000008', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '7 days' + interval '2 hours'),
  ('00000000-0000-0000-00a3-000000000802', '00000000-0000-0000-00a0-000000000008', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Mega-Trade', NULL, now() - interval '7 days' + interval '4 hours'),
  ('00000000-0000-0000-00a3-000000000803', '00000000-0000-0000-00a0-000000000008', 'AWAITING_PAYMENT', 'PAID', 'SYSTEM', 'karta (Stripe)', NULL, now() - interval '7 days' + interval '6 hours'),
  ('00000000-0000-0000-00a3-000000000804', '00000000-0000-0000-00a0-000000000008', 'PAID', 'IN_PROCESSING', 'SYSTEM', 'Mega-Trade', NULL, now() - interval '7 days' + interval '8 hours'),
  ('00000000-0000-0000-00a3-000000000805', '00000000-0000-0000-00a0-000000000008', 'IN_PROCESSING', 'SHIPPED', 'SYSTEM', 'kurs TR-0408', NULL, now() - interval '7 days' + interval '10 hours'),
  ('00000000-0000-0000-00a3-000000000806', '00000000-0000-0000-00a0-000000000008', 'SHIPPED', 'DELIVERED', 'SYSTEM', '', NULL, now() - interval '5 days'),
  ('00000000-0000-0000-00a3-000000000807', '00000000-0000-0000-00a0-000000000008', 'DELIVERED', 'DISPUTED', 'SYSTEM', '', NULL, now() - interval '5 days')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000008', 'DISPUTED', NULL, 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000000801', '00000000-0000-0000-00a0-000000000008', 'FV/MGT/2026/11/0008', 'GOODS', 2742.90, 2742.90, 'PAID', now() - interval '7 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000000802', '00000000-0000-0000-00a0-000000000008', 'FV/NXL/2026/11/0008', 'TRANSPORT', 295.20, 295.20, 'PAID', now() - interval '7 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.order_shipments (shipment_id, order_id, shipment_number, warehouse_id, status, trip_number, driver_name, picked_up_at, delivered_at, in_full, within_window, received_by, pod_id) VALUES
  ('00000000-0000-0000-00a5-000000000008', '00000000-0000-0000-00a0-000000000008', 'DST/2026/11/0008', '00000000-0000-0000-0002-000000000030', 'DELIVERED', 'TR-0408', 'Damian Wilk', now() - interval '4 days', now() - interval '5 days', false, true, 'Jan Kowalski', 'POD-0008') ON CONFLICT (shipment_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000009', 'ZAM/2026/11/0009', '00000000-0000-0000-00a9-000000000009', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'purchaser@baltyk.pl', 'CHECKOUT', 'DRAFT',
  35600.00, 8325.14, 596.27, 44521.41, 0, 1068.00, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true, date_trunc('day', now() - interval '0 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '0 days') + interval '2 days 12 hours', 'FALLBACK', 'Agro-Pol S.A.',
  'Szczecin', '7122903451', 82, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() - interval '0 days' + interval '48 hours', 'B', true, NULL, NULL, NULL, NULL, NULL,
  now() - interval '0 days', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000000901', '00000000-0000-0000-00a0-000000000009', 1, '00000000-0000-0000-0001-000000000001', 'mp-npk-25', 'Nawóz NPK 15-15-15 25 kg', '5901234000017', 400, 'worek', 89.00, 'prog', 23, 35600.00, 8188.00, 3, 1068.00, 62.00) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000000900', '00000000-0000-0000-00a0-000000000009', NULL, 'DRAFT', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '0 days' + interval '0 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000009', 'RISK_REVIEW', now() + interval '20 hours', 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000010', 'ZAM/2026/11/0010', '00000000-0000-0000-00a9-000000000010', '00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000020', 'purchaser@megatrade.pl', 'CHECKOUT', 'AWAITING_PAYMENT',
  1935.00, 541.65, 420.00, 2896.65, 0, 58.05, '20000000-0000-0000-0000-000000000031', 'Centrum dystrybucyjne Poznań', 'ul. Głogowska 210, 60-104 Poznań', 'Poznań', true, date_trunc('day', now() - interval '1 days') + interval '2 days 8 hours', date_trunc('day', now() - interval '1 days') + interval '2 days 12 hours', 'FALLBACK', 'Agro-Pol S.A.',
  'Szczecin', '7122903451', 82, 'Mega-Trade sp. z o.o.', 'Mega-Trade sp. z o.o.', '7781405674', 'ul. Głogowska 210, Poznań', 48, now() - interval '2 hours' + interval '48 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '1 days', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000001001', '00000000-0000-0000-00a0-000000000010', 1, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30', 'Pasza dla bydła 30 kg', '5901234000024', 30, 'worek', 64.50, 'cennik', 23, 1935.00, 445.05, 3, 58.05, 47.10) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000001001', '00000000-0000-0000-00a0-000000000010', '00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0001-000000000002', 'P/2026/10/101', 30, NULL) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000001000', '00000000-0000-0000-00a0-000000000010', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@megatrade.pl', NULL, now() - interval '1 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000001001', '00000000-0000-0000-00a0-000000000010', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '1 days' + interval '0 hours'),
  ('00000000-0000-0000-00a3-000000001002', '00000000-0000-0000-00a0-000000000010', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '1 days' + interval '0 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000010', 'AWAITING_PAYMENT', now() + interval '40 hours', 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00a4-000000001001', '00000000-0000-0000-00a0-000000000010', 'FV/AGR/2026/11/0010', 'GOODS', 2380.05, 0, 'ISSUED', now() - interval '1 days' + interval '48 hours'),
  ('00000000-0000-0000-00a4-000000001002', '00000000-0000-0000-00a0-000000000010', 'FV/NXL/2026/11/0010', 'TRANSPORT', 516.60, 0, 'ISSUED', now() - interval '1 days' + interval '48 hours')
ON CONFLICT (invoice_id) DO NOTHING;

INSERT INTO orders.disputes (id, number, order_id, opened_by, reason, offer_id, quantity, description, claim_gross, photos, status, opened_at, updated_at) VALUES
  ('00000000-0000-0000-00a6-000000000001', 'SPR/2026/11/0001', '00000000-0000-0000-00a0-000000000008', 'BUYER', 'damage', '00000000-0000-0000-0001-000000000003', 4, 'Cztery rolki z uszkodzonym rdzeniem, folia rozdarta przy rozładunku.', 206.64, 3, 'OPEN', now() - interval '4 days', now() - interval '4 days')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.dispute_messages (id, dispute_id, author, role, text, created_at) VALUES
  ('00000000-0000-0000-00a7-000000000001', '00000000-0000-0000-00a6-000000000001', 'purchaser@baltyk.pl', 'buyer', 'Zdjęcia w załączniku, uszkodzenia odnotowane w PoD.', now() - interval '4 days')
ON CONFLICT (id) DO NOTHING;

INSERT INTO orders.risk_reviews (id, order_id, rules, buyer_tier, buyer_score, amount_gross, held_at, status) VALUES
  ('00000000-0000-0000-00a8-000000000001', '00000000-0000-0000-00a0-000000000009', 'R2', 'B', 68, 44521.41, now() - interval '1 hour', 'PENDING')
ON CONFLICT (id) DO NOTHING;

INSERT INTO orders.price_agreements (id, buyer_company_id, seller_company_id, offer_id, agreed_price_net, min_qty, valid_from, valid_to) VALUES
  ('00000000-0000-0000-00aa-000000000001', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0001-000000000001', 84.50, 20, DATE '2026-01-01', DATE '2026-12-31')
ON CONFLICT (id) DO NOTHING;

SELECT setval('orders.order_number_seq', GREATEST((SELECT last_value FROM orders.order_number_seq), 100));
SELECT setval('orders.dispute_number_seq', GREATEST((SELECT last_value FROM orders.dispute_number_seq), 100));

-- ZAM/2026/11/0011: PAID order of Agro-Pol (STG1) waiting in the warehouse picking queue. Aligned with inventory
-- V907 (CONFIRMED reservation + fulfilment order PAID), billing (paid FV goods + transport) and logistic
-- (shipment DST/2026/11/0111 AWAITING_READINESS). 20 × NPK 89.00 = 1780.00 net + delivery 240.00 net, VAT 23 %.
INSERT INTO orders.checkout_groups (id, buyer_company_id, created_by_user_id, idempotency_key, request_hash, created_at) VALUES
  ('00000000-0000-0000-00a9-000000000011', '00000000-0000-0000-0000-000000000010', NULL, NULL, 'seed', now() - interval '5 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.orders (id, order_number, checkout_group_id, buyer_company_id, seller_company_id, placed_by, source, status,
  goods_net, vat_amount, delivery_price_net, total_gross, paid_gross, commission_net, delivery_location_id, location_name,
  location_address, location_city, location_has_geo, delivery_window_from, delivery_window_to, quote_source, seller_name,
  seller_city, seller_nip, seller_score, buyer_name, buyer_legal_name, buyer_nip, buyer_address, payment_window_hours,
  payment_due_at, risk_tier, risk_review, cancel_reason, cancel_message, cancelled_by, cancelled_at, payment_failure,
  placed_at, delivered_at, completed_at, in_full, on_time)
VALUES ('00000000-0000-0000-00a0-000000000011', 'ZAM/2026/11/0011', '00000000-0000-0000-00a9-000000000011', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000020', 'purchaser@baltyk.pl', 'CHECKOUT', 'PAID',
  1780.00, 464.60, 240.00, 2484.60, 2484.60, 53.40, '20000000-0000-0000-0000-000000000011', 'Magazyn główny Gdańsk', 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', true,
  ((now() AT TIME ZONE 'Europe/Warsaw')::date + 1 + time '08:00') AT TIME ZONE 'Europe/Warsaw', ((now() AT TIME ZONE 'Europe/Warsaw')::date + 1 + time '14:00') AT TIME ZONE 'Europe/Warsaw', 'FALLBACK', 'Agro-Pol S.A.',
  'Szczecin', '7122903451', 82, 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'ul. Długie Pobrzeże 12, Gdańsk', 48, now() + interval '43 hours', 'B', false, NULL, NULL, NULL, NULL, NULL,
  now() - interval '5 hours', NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_lines (id, order_id, line_no, offer_id, master_product_id, product_name, gtin, quantity, unit, unit_price_net, price_source, vat_rate, line_net, line_vat, commission_rate_pct, commission_net, unit_cost_estimate)
VALUES ('00000000-0000-0000-00a1-000000001101', '00000000-0000-0000-00a0-000000000011', 1, '00000000-0000-0000-0001-000000000001', 'mp-npk-25', 'Nawóz NPK 15-15-15 25 kg', '5901234000017', 20, 'worek', 89.00, 'cennik', 23, 1780.00, 409.40, 3, 53.40, 62.00) ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_allocations (id, order_id, warehouse_id, offer_id, batch_number, quantity, expiry_date) VALUES ('00000000-0000-0000-00a2-000000001101', '00000000-0000-0000-00a0-000000000011', '00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0001-000000000001', 'P/2026/10/011', 20, DATE '2028-10-01') ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at) VALUES
  ('00000000-0000-0000-00a3-000000001100', '00000000-0000-0000-00a0-000000000011', NULL, 'SUBMITTED', 'SYSTEM', 'purchaser@baltyk.pl', NULL, now() - interval '5 hours'),
  ('00000000-0000-0000-00a3-000000001101', '00000000-0000-0000-00a0-000000000011', 'SUBMITTED', 'RESERVED', 'SYSTEM', '', NULL, now() - interval '5 hours' + interval '1 minute'),
  ('00000000-0000-0000-00a3-000000001102', '00000000-0000-0000-00a0-000000000011', 'RESERVED', 'AWAITING_PAYMENT', 'SYSTEM', 'Agro-Pol', NULL, now() - interval '5 hours' + interval '2 minutes'),
  ('00000000-0000-0000-00a3-000000001103', '00000000-0000-0000-00a0-000000000011', 'AWAITING_PAYMENT', 'PAID', 'SYSTEM', 'karta (Stripe)', NULL, now() - interval '3 hours')
ON CONFLICT (id) DO NOTHING;
INSERT INTO orders.order_saga (order_id, step, deadline_at, attempts, expected_invoice_kinds, pending_compensations) VALUES ('00000000-0000-0000-00a0-000000000011', 'FULFILLING', now() + interval '2 days', 0, 'GOODS,TRANSPORT', '') ON CONFLICT (order_id) DO NOTHING;
INSERT INTO orders.order_invoices (invoice_id, order_id, number, kind, gross, paid, status, due_at) VALUES
  ('00000000-0000-0000-00b0-000000001101', '00000000-0000-0000-00a0-000000000011', 'FV/2026/11/01101', 'GOODS', 2189.40, 2189.40, 'PAID', now() + interval '43 hours'),
  ('00000000-0000-0000-00b0-000000001102', '00000000-0000-0000-00a0-000000000011', 'FV/2026/11/01102', 'TRANSPORT', 295.20, 295.20, 'PAID', now() + interval '43 hours')
ON CONFLICT (invoice_id) DO NOTHING;
INSERT INTO orders.order_shipments (shipment_id, order_id, shipment_number, warehouse_id, status, trip_number, driver_name, picked_up_at, delivered_at, in_full, within_window, received_by, pod_id) VALUES
  ('54000000-0000-0000-0000-000000000111', '00000000-0000-0000-00a0-000000000011', 'DST/2026/11/0111', '00000000-0000-0000-0002-000000000020', 'CREATED', NULL, NULL, NULL, NULL, NULL, NULL, NULL, NULL) ON CONFLICT (shipment_id) DO NOTHING;

-- =====================================================================================================================
-- F-41: canonical demo identity + data hygiene, re-applied to databases seeded before the change or touched by E2E runs.
-- Source of truth: users seed (backend/README.md "Canonical demo identity"). Directory / snapshot names are the legal
-- names, as users publishes them in Company* events (payload `name` = companies.legal_name). Idempotent: keyed by
-- ids, re-running converges to the same state.
-- =====================================================================================================================
UPDATE orders.company_directory SET name = 'Nexlify Platform sp. z o.o.', legal_name = 'Nexlify Platform sp. z o.o.', nip = '5252812355',
       city = 'Szczecin', address = 'ul. Wały Chrobrego 1', updated_at = now()
WHERE company_id = '00000000-0000-0000-0000-000000000001';
UPDATE orders.company_directory SET name = 'Hurtownia Bałtyk sp. z o.o.', legal_name = 'Hurtownia Bałtyk sp. z o.o.', nip = '5833012343',
       city = 'Gdańsk', address = 'ul. Długie Pobrzeże 12', updated_at = now()
WHERE company_id = '00000000-0000-0000-0000-000000000010';
UPDATE orders.company_directory SET name = 'Agro-Pol S.A.', legal_name = 'Agro-Pol S.A.', nip = '7122903451',
       city = 'Szczecin', address = 'ul. Rolnicza 7', updated_at = now()
WHERE company_id = '00000000-0000-0000-0000-000000000020';
UPDATE orders.company_directory SET name = 'Mega-Trade sp. z o.o.', legal_name = 'Mega-Trade sp. z o.o.', nip = '7781405674',
       city = 'Poznań', address = 'ul. Głogowska 210', updated_at = now()
WHERE company_id = '00000000-0000-0000-0000-000000000030';

-- Seller / buyer snapshots on every order of the demo tenants (seeded and E2E-created alike).
UPDATE orders.orders SET seller_name = 'Agro-Pol S.A.', seller_city = 'Szczecin', seller_nip = '7122903451'
WHERE seller_company_id = '00000000-0000-0000-0000-000000000020';
UPDATE orders.orders SET seller_name = 'Mega-Trade sp. z o.o.', seller_city = 'Poznań', seller_nip = '7781405674'
WHERE seller_company_id = '00000000-0000-0000-0000-000000000030';
UPDATE orders.orders SET buyer_name = 'Hurtownia Bałtyk sp. z o.o.', buyer_legal_name = 'Hurtownia Bałtyk sp. z o.o.',
       buyer_nip = '5833012343', buyer_address = 'ul. Długie Pobrzeże 12, Gdańsk'
WHERE buyer_company_id = '00000000-0000-0000-0000-000000000010';
UPDATE orders.orders SET buyer_name = 'Mega-Trade sp. z o.o.', buyer_legal_name = 'Mega-Trade sp. z o.o.',
       buyer_nip = '7781405674', buyer_address = 'ul. Głogowska 210, Poznań'
WHERE buyer_company_id = '00000000-0000-0000-0000-000000000030';

-- Delivery location of the seeded orders = users company_locations (id, name, address, geo).
UPDATE orders.orders SET delivery_location_id = '20000000-0000-0000-0000-000000000011', location_name = 'Magazyn główny Gdańsk',
       location_address = 'ul. Elbląska 61, 80-718 Gdańsk', location_city = 'Gdańsk', location_has_geo = true,
       location_lat = 54.3721, location_lon = 18.6738
WHERE id IN ('00000000-0000-0000-00a0-000000000001', '00000000-0000-0000-00a0-000000000002', '00000000-0000-0000-00a0-000000000003',
             '00000000-0000-0000-00a0-000000000004', '00000000-0000-0000-00a0-000000000005', '00000000-0000-0000-00a0-000000000006',
             '00000000-0000-0000-00a0-000000000007', '00000000-0000-0000-00a0-000000000008', '00000000-0000-0000-00a0-000000000009',
             '00000000-0000-0000-00a0-000000000011');
UPDATE orders.orders SET delivery_location_id = '20000000-0000-0000-0000-000000000031', location_name = 'Centrum dystrybucyjne Poznań',
       location_address = 'ul. Głogowska 210, 60-104 Poznań', location_city = 'Poznań', location_has_geo = true,
       location_lat = 52.3858, location_lon = 16.8813
WHERE id = '00000000-0000-0000-00a0-000000000010';

-- Goods invoices of Mega-Trade orders carry the Mega-Trade series (billing seeds 0006 with the same number).
UPDATE orders.order_invoices SET number = 'FV/MGT/' || substr(number, 8)
WHERE invoice_id IN ('00000000-0000-0000-00a4-000000000201', '00000000-0000-0000-00a4-000000000401',
                     '00000000-0000-0000-00a4-000000000601', '00000000-0000-0000-00a4-000000000801')
  AND number LIKE 'FV/AGR/%';

-- Placed by the demo purchasers (users seed e-mails), driver = users …0008.
UPDATE orders.orders SET placed_by = 'purchaser@baltyk.pl'
WHERE placed_by = 'zakupy@baltyk.example' AND buyer_company_id = '00000000-0000-0000-0000-000000000010';
UPDATE orders.orders SET placed_by = 'purchaser@megatrade.pl'
WHERE placed_by = 'zakupy@baltyk.example' AND buyer_company_id = '00000000-0000-0000-0000-000000000030';
UPDATE orders.order_status_history h SET note = o.placed_by
FROM orders.orders o WHERE o.id = h.order_id AND h.note = 'zakupy@baltyk.example';
UPDATE orders.dispute_messages SET author = 'purchaser@baltyk.pl' WHERE author = 'zakupy@baltyk.example';
UPDATE orders.order_shipments SET driver_name = 'Damian Wilk' WHERE driver_name IN ('Marek Nowicki', 'Tomasz Mazur');

-- GTINs: the master product determines the GTIN (inventory master_products, GS1 check digit valid). Fixes the
-- seeded invalid check digits and E2E lines that carry an SKU or a truncated value instead of a GTIN.
UPDATE orders.order_lines l SET gtin = m.gtin
FROM (VALUES ('mp-npk-25', '5901234000017'), ('20000000-0000-0000-0000-000000000201', '5901234000017'),
             ('mp-pasza-30', '5901234000024'), ('20000000-0000-0000-0000-000000000202', '5901234000024'),
             ('mp-folia-23', '5901234000031'), ('20000000-0000-0000-0000-000000000203', '5901234000031'),
             ('mp-paleta-eur', '5901234000048'), ('20000000-0000-0000-0000-000000000204', '5901234000048'),
             ('20000000-0000-0000-0000-000000000001', '5901234123457'), ('20000000-0000-0000-0000-000000000002', '5901234567015'),
             ('20000000-0000-0000-0000-000000000003', '5905513002211'), ('20000000-0000-0000-0000-000000000004', '5900000120089'),
             ('20000000-0000-0000-0000-000000000005', '5906660102236'), ('20000000-0000-0000-0000-000000000006', '5907712000418'),
             ('20000000-0000-0000-0000-000000000007', '5907712000531'), ('20000000-0000-0000-0000-000000000009', '5901234999014'),
             ('20000000-0000-0000-0000-000000000010', '5907712000470'), ('20000000-0000-0000-0000-000000000011', '5901234567206'),
             ('20000000-0000-0000-0000-000000000012', '5901234123440'), ('20000000-0000-0000-0000-000000000013', '5907712000401'),
             ('20000000-0000-0000-0000-000000000014', '5901234123464'), ('20000000-0000-0000-0000-000000000015', '5906660102243'))
     AS m(master_product_id, gtin)
WHERE l.master_product_id = m.master_product_id AND l.gtin IS DISTINCT FROM m.gtin;

-- Unpaid leftovers. The checkout risk rule R4 rejects a buyer with >= MAX_UNPAID orders in AWAITING_PAYMENT /
-- PAYMENT_FAILED (tier C, used when the risk projection is stale: 3). The seed keeps exactly two unpaid demo orders
-- of Hurtownia Bałtyk (0005 AWAITING_PAYMENT, 0006 PAYMENT_FAILED; billing seeds their invoices) and cancels every
-- other unpaid order left over by E2E runs, e.g. ZAM/2026/11/0101 (c77038dd-…, no invoices in billing). Orders
-- placed during the last hour are spared, so a checkout being tested right now is not cancelled under its feet.
CREATE TEMP TABLE seed_unpaid_leftovers ON COMMIT DROP AS
SELECT id, status FROM orders.orders
WHERE status IN ('AWAITING_PAYMENT', 'PAYMENT_FAILED')
  AND (id = 'c77038dd-b10d-4773-82ec-1839ec34765f'
       OR (id::text NOT LIKE '00000000-0000-0000-00a0-%' AND placed_at < now() - interval '1 hour'));
INSERT INTO orders.order_status_history (id, order_id, from_status, to_status, changed_by, note, reason, changed_at)
SELECT md5('seed-f41-cancel-' || id::text)::uuid, id, status, 'CANCELLED', 'SYSTEM', 'Porządkowanie danych demo (seed)',
       'PAYMENT_TIMEOUT', now()
FROM seed_unpaid_leftovers
ON CONFLICT (id) DO NOTHING;
UPDATE orders.orders o SET status = 'CANCELLED', cancel_reason = 'PAYMENT_TIMEOUT', cancelled_by = 'SYSTEM',
       cancel_message = 'Brak płatności — zamówienie anulowane przy porządkowaniu danych demo', cancelled_at = now(),
       updated_at = now()
FROM seed_unpaid_leftovers x WHERE o.id = x.id;
UPDATE orders.order_invoices i SET status = 'CANCELLED'
FROM seed_unpaid_leftovers x WHERE i.order_id = x.id AND i.status <> 'PAID';
UPDATE orders.order_saga s SET step = 'DONE', deadline_at = NULL, pending_compensations = '', updated_at = now()
FROM seed_unpaid_leftovers x WHERE s.order_id = x.id;

-- Order numbers: other seeds reference ZAM/2026/11/01xx (billing invoices, logistic shipments, inventory documents)
-- and analytics ZAM/YYYY/MM/0001…0300 for orders that orders does not hold; start live numbering above them.
SELECT setval('orders.order_number_seq', GREATEST((SELECT last_value FROM orders.order_number_seq), 1000));
