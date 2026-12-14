-- DEV ONLY (profile `local`): profit marts for the canonical demo orders ZAM/2026/11/0001…0011 (ids …00a0-…), which
-- the orders seed (orders/db/seed/R__local_seed_orders.sql) writes straight into orders_db without publishing events,
-- so the event replay of ProfitMartListener can never see them. Every value mirrors an upstream seed, nothing is made
-- up here:
--   lines, qty, unit price, line commission, unit_cost_estimate  ← orders seed (order_lines)
--   cogs_actual of 0003 (WZ 50 × 47.10, batch P/2026/10/012)    ← inventory seed (batch_movements)
--   delivery_price_net                                            ← orders seed = billing seed TRANSPORT net
--   delivery_alloc_cost                                           ← NULL: logistics has no planned shipment for them
-- 0009 (DRAFT) was never submitted; 0006 (PAYMENT_FAILED) and 0007 (CANCELLED) are kept as cancelled.
-- Rows are origin = 'SEED'; a real OrderSubmitted for the same id overwrites them (origin = 'EVENT').

DELETE FROM profit_facts WHERE order_id IN (SELECT order_id FROM platform_revenue_facts WHERE origin = 'SEED');
DELETE FROM platform_revenue_facts WHERE origin = 'SEED';

CREATE TEMP TABLE seed_profit_orders (n INT, seller TEXT, buyer TEXT, age INTERVAL, goods NUMERIC, commission NUMERIC,
                                      delivery NUMERIC, completed_age INTERVAL, cancelled BOOLEAN) ON COMMIT DROP;
INSERT INTO seed_profit_orders VALUES
    (1,  '20', '10', INTERVAL '12 days',   4850.00, 145.50, 596.27, INTERVAL '7 days', FALSE),
    (2,  '30', '10', INTERVAL '6 days',    2520.00,  75.60, 180.00, NULL, FALSE),
    (3,  '20', '10', INTERVAL '4 days',    3225.00,  96.75, 420.00, NULL, FALSE),
    (4,  '30', '10', INTERVAL '3 days',    2658.00,  79.74, 240.00, NULL, FALSE),
    (5,  '20', '10', INTERVAL '1 days',     890.00,  26.70, 596.27, NULL, FALSE),
    (6,  '30', '10', INTERVAL '1 days',    1100.00,  33.00, 180.00, NULL, TRUE),
    (7,  '20', '10', INTERVAL '8 days',     645.00,  19.35, 596.27, NULL, TRUE),
    (8,  '30', '10', INTERVAL '7 days',    2230.00,  66.90, 240.00, NULL, FALSE),
    (10, '20', '30', INTERVAL '1 days',    1935.00,  58.05, 420.00, NULL, FALSE),
    (11, '20', '10', INTERVAL '21 hours',  1780.00,  53.40, 240.00, NULL, FALSE);

CREATE TEMP TABLE seed_profit_lines (n INT, line_no INT, offer TEXT, master TEXT, name TEXT, qty NUMERIC, unit TEXT,
                                     goods NUMERIC, commission NUMERIC, unit_cost NUMERIC, source TEXT,
                                     actual NUMERIC, batches TEXT) ON COMMIT DROP;
INSERT INTO seed_profit_lines VALUES
    (1,  1, '00000000-0000-0000-0001-000000000001', 'mp-npk-25',     'Nawóz NPK 15-15-15 25 kg',   40, 'worek', 3560.00, 106.80, 62.00, 'cennik', NULL, NULL),
    (1,  2, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30',   'Pasza dla bydła 30 kg',      20, 'worek', 1290.00,  38.70, 47.10, 'cennik', NULL, NULL),
    (2,  1, '00000000-0000-0000-0001-000000000003', 'mp-folia-23',   'Folia stretch 23 µm 1,5 kg', 60, 'rolka', 2520.00,  75.60, 31.40, 'prog',   NULL, NULL),
    (3,  1, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30',   'Pasza dla bydła 30 kg',      50, 'worek', 3225.00,  96.75, 47.10, 'prog',   2355.00, 'P/2026/10/012'),
    (4,  1, '00000000-0000-0000-0001-000000000003', 'mp-folia-23',   'Folia stretch 23 µm 1,5 kg', 24, 'rolka', 1008.00,  30.24, 31.40, 'cennik', NULL, NULL),
    (4,  2, '00000000-0000-0000-0001-000000000004', 'mp-paleta-eur', 'Paleta EUR 1200×800',        30, 'szt.',  1650.00,  49.50, 41.00, 'cennik', NULL, NULL),
    (5,  1, '00000000-0000-0000-0001-000000000001', 'mp-npk-25',     'Nawóz NPK 15-15-15 25 kg',   10, 'worek',  890.00,  26.70, 62.00, 'cennik', NULL, NULL),
    (6,  1, '00000000-0000-0000-0001-000000000004', 'mp-paleta-eur', 'Paleta EUR 1200×800',        20, 'szt.',  1100.00,  33.00, 41.00, 'cennik', NULL, NULL),
    (7,  1, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30',   'Pasza dla bydła 30 kg',      10, 'worek',  645.00,  19.35, 47.10, 'cennik', NULL, NULL),
    (8,  1, '00000000-0000-0000-0001-000000000003', 'mp-folia-23',   'Folia stretch 23 µm 1,5 kg', 40, 'rolka', 1680.00,  50.40, 31.40, 'cennik', NULL, NULL),
    (8,  2, '00000000-0000-0000-0001-000000000004', 'mp-paleta-eur', 'Paleta EUR 1200×800',        10, 'szt.',   550.00,  16.50, 41.00, 'cennik', NULL, NULL),
    (10, 1, '00000000-0000-0000-0001-000000000002', 'mp-pasza-30',   'Pasza dla bydła 30 kg',      30, 'worek', 1935.00,  58.05, 47.10, 'cennik', NULL, NULL),
    (11, 1, '00000000-0000-0000-0001-000000000001', 'mp-npk-25',     'Nawóz NPK 15-15-15 25 kg',   20, 'worek', 1780.00,  53.40, 62.00, 'cennik', NULL, NULL);

INSERT INTO platform_revenue_facts (order_id, order_number, seller_company_id, buyer_company_id, source, placed_at,
                                    goods_net, commission_snapshot, commission_net, delivery_price_net, order_date,
                                    completed_at, cancelled_at, origin)
SELECT ('00000000-0000-0000-00a0-' || lpad(o.n::text, 12, '0'))::uuid,
       'ZAM/2026/11/' || lpad(o.n::text, 4, '0'),
       ('00000000-0000-0000-0000-0000000000' || o.seller)::uuid,
       ('00000000-0000-0000-0000-0000000000' || o.buyer)::uuid,
       'CHECKOUT', NOW() - o.age, o.goods, o.commission, o.commission, o.delivery,
       (NOW() - o.age)::date,
       CASE WHEN o.completed_age IS NOT NULL THEN NOW() - o.completed_age END,
       CASE WHEN o.cancelled THEN NOW() - o.age + INTERVAL '6 hours' END,
       'SEED'
FROM seed_profit_orders o
ON CONFLICT (order_id) DO NOTHING;

INSERT INTO profit_facts (order_id, line_no, seller_company_id, buyer_company_id, offer_id, master_product_id,
                          product_name, unit, qty, goods_net, cogs_estimate, cogs_actual, commission_net, price_source,
                          batches, order_date, completed_at)
SELECT h.order_id, l.line_no, h.seller_company_id, h.buyer_company_id, l.offer, l.master, l.name, l.unit, l.qty, l.goods,
       round(l.qty * l.unit_cost, 2), l.actual, l.commission, l.source, l.batches, h.order_date, h.completed_at
FROM seed_profit_lines l
JOIN platform_revenue_facts h ON h.order_id = ('00000000-0000-0000-00a0-' || lpad(l.n::text, 12, '0'))::uuid
WHERE h.origin = 'SEED'
ON CONFLICT (order_id, line_no) DO NOTHING;
