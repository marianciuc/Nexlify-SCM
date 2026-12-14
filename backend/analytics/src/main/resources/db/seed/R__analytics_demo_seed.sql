-- DEV ONLY (profile `local`): backdated projections for the shared demo tenants, so dashboards are not empty
-- before real events flow (WP-17 risk: "seed creates data in the past"). Repeatable: removes its own rows first.
-- Rows are tagged by id prefix: orders a0…, invoices b0…, shipments c0…, planning runs d0…, rfqs e0….
-- Values are deterministic functions of the row index (no random()), dated relative to NOW().

DELETE FROM order_line_facts WHERE order_id::text LIKE 'a0000000-%';
DELETE FROM order_facts WHERE order_id::text LIKE 'a0000000-%';
DELETE FROM payment_facts WHERE invoice_id::text LIKE 'b0000000-%';
DELETE FROM shipment_facts WHERE shipment_id::text LIKE 'c0000000-%';
DELETE FROM planning_run_facts WHERE planning_run_id::text LIKE 'd0000000-%';
DELETE FROM rfq_facts WHERE rfq_id::text LIKE 'e0000000-%';

-- ---------------------------------------------------------------------------------------- companies
-- Canonical demo identity (users seed, backend/README.md): name = users legal_name (= Company* event `name`), NIP.
INSERT INTO company_dim (company_id, name, nip, capabilities, kyb_risk, registered_at, verified_at, blocked, last_event_at)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'Nexlify Platform sp. z o.o.', '5252812355', 'PLATFORM,CARRY', 'LOW', NOW() - INTERVAL '420 days', NOW() - INTERVAL '420 days', FALSE, NOW()),
    ('00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.', '5833012343', 'BUY', 'LOW', NOW() - INTERVAL '150 days', NOW() - INTERVAL '148 days', FALSE, NOW()),
    ('00000000-0000-0000-0000-000000000020', 'Agro-Pol S.A.', '7122903451', 'SELL', 'LOW', NOW() - INTERVAL '230 days', NOW() - INTERVAL '226 days', FALSE, NOW()),
    ('00000000-0000-0000-0000-000000000030', 'Mega-Trade sp. z o.o.', '7781405674', 'BUY,SELL', 'MEDIUM', NOW() - INTERVAL '95 days', NOW() - INTERVAL '40 days', FALSE, NOW())
ON CONFLICT (company_id) DO UPDATE SET
    name = EXCLUDED.name, nip = EXCLUDED.nip, capabilities = EXCLUDED.capabilities, kyb_risk = EXCLUDED.kyb_risk,
    registered_at = EXCLUDED.registered_at, verified_at = EXCLUDED.verified_at;

-- ---------------------------------------------------------------------------------------- orders
-- 220 orders over the last ~210 days + 80 orders one year earlier (GMV trend "previous").
CREATE TEMP TABLE seed_products (idx INT, offer_id TEXT, name TEXT, category_key TEXT, category_label TEXT,
                                 unit TEXT, price NUMERIC, cost NUMERIC) ON COMMIT DROP;
INSERT INTO seed_products VALUES
    (1, 'off-agro-jablka-15', 'Jabłka Szampion, skrzynka 15 kg', 'food', 'Spożywcze', 'skrz.', 42.00, 31.50),
    (2, 'off-agro-ziemniaki-25', 'Ziemniaki jadalne, worek 25 kg', 'food', 'Spożywcze', 'worek', 38.50, 29.80),
    (3, 'off-agro-folia-500', 'Folia stretch 23 µm, 500 mm', 'packaging', 'Opakowania', 'rolka', 21.90, 16.20),
    (4, 'off-agro-karton-640', 'Karton klapowy 640×400×400', 'packaging', 'Opakowania', 'szt.', 4.80, 3.10),
    (5, 'off-agro-plyn-5', 'Płyn myjący ChemPol Pro 5 l', 'chemicals', 'Chemia', 'kan.', 36.00, 27.40),
    (6, 'off-agro-rekawice-l', 'Rękawice nitrylowe L, 100 szt.', 'bhp', 'BHP', 'op.', 24.50, 18.90),
    (7, 'off-agro-worki-60', 'Worki na odpady 60 l, 50 szt.', 'packaging', 'Opakowania', 'op.', 12.40, 8.60),
    (8, 'off-agro-szczotka-40', 'Szczotka do podłóg 40 cm', 'other', 'Inne', 'szt.', 19.90, 14.10);

CREATE TEMP TABLE seed_orders ON COMMIT DROP AS
SELECT i,
       ('a0000000-0000-0000-0000-' || lpad(i::text, 12, '0'))::uuid AS order_id,
       CASE WHEN i <= 220 THEN NOW() - (i * INTERVAL '22 hours 48 minutes') - ((i % 7) * INTERVAL '1 hour')
            ELSE NOW() - INTERVAL '365 days' - ((i - 220) * INTERVAL '2 days 7 hours') END AS submitted_at,
       CASE i % 5 WHEN 3 THEN '00000000-0000-0000-0000-000000000030'::uuid ELSE '00000000-0000-0000-0000-000000000010'::uuid END AS buyer,
       CASE i % 5 WHEN 4 THEN '00000000-0000-0000-0000-000000000030'::uuid ELSE '00000000-0000-0000-0000-000000000020'::uuid END AS seller
FROM generate_series(1, 300) AS i;

ALTER TABLE seed_orders ADD COLUMN age_days NUMERIC;
UPDATE seed_orders SET age_days = EXTRACT(EPOCH FROM (NOW() - submitted_at)) / 86400;

INSERT INTO order_line_facts (order_id, line_key, offer_id, product_id, sku, product_name, category_key, category_label,
                              quantity, unit, unit_price_net, line_net, cogs_net)
SELECT o.order_id, 'L' || j, p.offer_id, p.offer_id, upper(p.offer_id), p.name, p.category_key, p.category_label,
       q.qty, p.unit, p.price, round(q.qty * p.price, 2),
       CASE WHEN o.age_days >= 4 OR o.i > 220 THEN round(q.qty * p.cost, 2) END
FROM seed_orders o
CROSS JOIN LATERAL generate_series(1, 1 + o.i % 3) AS j
JOIN seed_products p ON p.idx = CASE j WHEN 1 THEN 1 + o.i % 2 WHEN 2 THEN 3 + o.i % 3 ELSE 6 + o.i % 3 END
CROSS JOIN LATERAL (SELECT (CASE WHEN p.idx IN (5, 8) THEN 4 + ((o.i * 11 + j * 7) % 31)        -- erratic demand (Z)
                                 WHEN p.idx IN (3, 6) THEN 18 + ((o.i * 7 + j) % 14)            -- moderate (Y)
                                 ELSE 24 + ((o.i + j) % 5) END)::numeric AS qty) q;              -- stable (X)

INSERT INTO order_facts (order_id, order_number, buyer_company_id, seller_company_id, source, status, status_at, currency,
                         goods_net, delivery_price_net, solo_cost_net, allocated_cost_net, commission_net, cogs_net,
                         submitted_at, paid_at, shipped_at, delivered_at, completed_at, cancelled_at, cancel_reason,
                         on_time, in_full, lead_time_hours, disputed, dispute_upheld)
SELECT o.order_id,
       'ZAM/' || to_char(o.submitted_at, 'YYYY/MM') || '/' || lpad(o.i::text, 4, '0'),
       o.buyer, o.seller,
       CASE WHEN o.i % 13 = 0 THEN 'RFQ' ELSE 'CHECKOUT' END,
       s.status, o.submitted_at, 'PLN',
       g.goods, d.delivery, d.solo, round(d.solo * 0.68, 2), round(g.goods * 0.03, 2),
       CASE WHEN s.status IN ('DELIVERED', 'COMPLETED') THEN g.cogs END,
       o.submitted_at,
       CASE WHEN s.status <> 'CANCELLED' THEN o.submitted_at + INTERVAL '3 hours' END,
       CASE WHEN s.status IN ('IN_TRANSIT', 'DELIVERED', 'COMPLETED') THEN o.submitted_at + INTERVAL '20 hours' END,
       CASE WHEN s.status IN ('DELIVERED', 'COMPLETED') THEN o.submitted_at + l.hours * INTERVAL '1 hour' END,
       CASE WHEN s.status = 'COMPLETED' THEN o.submitted_at + l.hours * INTERVAL '1 hour' + INTERVAL '2 days' END,
       CASE WHEN s.status = 'CANCELLED' THEN o.submitted_at + INTERVAL '26 hours' END,
       CASE WHEN s.status = 'CANCELLED' THEN CASE WHEN o.i % 2 = 0 THEN 'OUT_OF_STOCK' ELSE 'PAYMENT_TIMEOUT' END END,
       CASE WHEN s.status IN ('DELIVERED', 'COMPLETED') THEN o.i % 11 <> 0 END,
       CASE WHEN s.status IN ('DELIVERED', 'COMPLETED') THEN o.i % 17 <> 0 END,
       CASE WHEN s.status IN ('DELIVERED', 'COMPLETED') THEN l.hours END,
       s.status = 'COMPLETED' AND o.i % 29 = 0,
       CASE WHEN s.status = 'COMPLETED' AND o.i % 29 = 0 THEN o.i % 58 = 0 END
FROM seed_orders o
CROSS JOIN LATERAL (SELECT CASE
        WHEN o.i % 23 = 0 THEN 'CANCELLED'
        WHEN o.i > 220 THEN 'COMPLETED'
        WHEN o.age_days < 2 THEN 'PAID'
        WHEN o.age_days < 4 THEN 'IN_TRANSIT'
        WHEN o.age_days < 7 THEN 'DELIVERED'
        ELSE 'COMPLETED' END AS status) s
CROSS JOIN LATERAL (SELECT COALESCE(SUM(lf.line_net), 0) AS goods,
                           COALESCE(SUM(lf.quantity * p.cost), 0)::numeric(15,2) AS cogs
                    FROM order_line_facts lf JOIN seed_products p ON p.offer_id = lf.offer_id
                    WHERE lf.order_id = o.order_id) g
CROSS JOIN LATERAL (SELECT (180 + (o.i % 6) * 35)::numeric AS delivery,
                           round((180 + (o.i % 6) * 35) * 1.32 + (o.i % 4) * 20, 2) AS solo) d
CROSS JOIN LATERAL (SELECT (30 + (o.i % 5) * 9 + CASE WHEN o.seller = '00000000-0000-0000-0000-000000000030' THEN 20 ELSE 0 END)::numeric AS hours) l;

-- ---------------------------------------------------------------------------------------- invoices (GOODS)
INSERT INTO payment_facts (invoice_id, order_id, kind, issuer_company_id, buyer_company_id, gross, paid, balance,
                           issued_at, due_at, paid_at, overdue, cancelled)
SELECT ('b0000000-0000-0000-0000-' || lpad(o.i::text, 12, '0'))::uuid, f.order_id, 'GOODS', f.seller_company_id,
       f.buyer_company_id, round(f.goods_net * 1.23, 2),
       CASE WHEN o.i % 9 = 0 THEN 0 ELSE round(f.goods_net * 1.23, 2) END,
       CASE WHEN o.i % 9 = 0 THEN round(f.goods_net * 1.23, 2) ELSE 0 END,
       f.submitted_at + INTERVAL '1 hour', f.submitted_at + INTERVAL '15 days',
       CASE WHEN o.i % 9 = 0 THEN NULL ELSE f.submitted_at + INTERVAL '3 hours' END,
       o.i % 9 = 0 AND f.submitted_at + INTERVAL '15 days' < NOW(),
       FALSE
FROM seed_orders o JOIN order_facts f ON f.order_id = o.order_id
WHERE f.status <> 'CANCELLED';

-- ---------------------------------------------------------------------------------------- shipments
INSERT INTO shipment_facts (shipment_id, order_id, solo_cost_net, allocated_cost_net, delivery_eta, picked_up_at,
                            delivered_at, within_window, in_full, failures, pickup_failures)
SELECT ('c0000000-0000-0000-0000-' || lpad(o.i::text, 12, '0'))::uuid, f.order_id, f.solo_cost_net,
       f.allocated_cost_net, f.delivered_at, f.shipped_at, f.delivered_at, f.on_time, f.in_full,
       CASE WHEN o.i % 31 = 0 THEN 1 ELSE 0 END, CASE WHEN o.i % 31 = 0 THEN 1 ELSE 0 END
FROM seed_orders o JOIN order_facts f ON f.order_id = o.order_id
WHERE f.status IN ('IN_TRANSIT', 'DELIVERED', 'COMPLETED');

-- ---------------------------------------------------------------------------------------- planning runs (120 days)
INSERT INTO planning_run_facts (planning_run_id, delivery_date, shipments, trips, unassigned, solo_cost_total,
                                plan_cost_total, savings, km_total, km_solo, co2_kg_total, co2_kg_solo,
                                avg_fill_weight, avg_fill_floor, avg_fill_volume, matrix_source,
                                carrier_company_id)
SELECT ('d0000000-0000-0000-0000-' || lpad(d::text, 12, '0'))::uuid,
       (NOW() - d * INTERVAL '1 day')::date,
       18 + d % 9, 4 + d % 3, CASE WHEN d % 11 = 0 THEN 1 ELSE 0 END,
       9000 + (d % 13) * 300, round((9000 + (d % 13) * 300) * 0.68, 2), round((9000 + (d % 13) * 300) * 0.32, 2),
       600 + (d % 7) * 40, round((600 + (d % 7) * 40) * 1.45, 2),
       round((600 + (d % 7) * 40) * 0.9, 2), round((600 + (d % 7) * 40) * 1.45 * 0.9, 2),
       0.58 + (d % 10) * 0.02, 0.62 + (d % 10) * 0.025, 0.55 + (d % 10) * 0.02,
       CASE WHEN d % 15 = 0 THEN 'FALLBACK' ELSE 'GRAPHHOPPER' END,
       '00000000-0000-0000-0000-000000000001'
FROM generate_series(1, 120) AS d
WHERE EXTRACT(ISODOW FROM NOW() - d * INTERVAL '1 day') < 6;

-- ---------------------------------------------------------------------------------------- tenders
INSERT INTO rfq_facts (rfq_id, rfq_number, buyer_company_id, published_at, bids, awarded_at, awarded_total, target_total)
SELECT ('e0000000-0000-0000-0000-' || lpad(r::text, 12, '0'))::uuid,
       'RFQ/2026/' || lpad(r::text, 4, '0'),
       CASE WHEN r % 3 = 0 THEN '00000000-0000-0000-0000-000000000030'::uuid ELSE '00000000-0000-0000-0000-000000000010'::uuid END,
       NOW() - r * INTERVAL '9 days', 1 + r % 4,
       CASE WHEN r > 1 THEN NOW() - r * INTERVAL '9 days' + INTERVAL '4 days' END,
       CASE WHEN r > 1 THEN 8000 + r * 450 END, CASE WHEN r > 1 THEN round((8000 + r * 450) * 1.07, 2) END
FROM generate_series(1, 12) AS r;

-- ---------------------------------------------------------------------------------------- yesterday's scores
-- Only "previous" values: the service recomputes on startup, so current scores come from the facts above and
-- the score-change column shows a real delta.
INSERT INTO risk_scores (company_id, buyer_risk, buyer_tier, seller_score, updated_at)
VALUES
    ('00000000-0000-0000-0000-000000000010', 21.00, 'A', NULL, NOW() - INTERVAL '7 days'),
    ('00000000-0000-0000-0000-000000000020', NULL, NULL, 89.00, NOW() - INTERVAL '7 days'),
    ('00000000-0000-0000-0000-000000000030', 36.00, 'B', 86.00, NOW() - INTERVAL '7 days')
ON CONFLICT (company_id) DO NOTHING;

-- F-41: line facts projected from E2E orders carry the order line GTIN as sku; GS1 check digit corrected.
UPDATE order_line_facts SET sku = CASE sku WHEN '5900000120086' THEN '5900000120089' WHEN '5901234000011' THEN '5901234000017' WHEN '5901234000028' THEN '5901234000024' WHEN '5901234000035' THEN '5901234000031' WHEN '5901234000042' THEN '5901234000048' WHEN '5901234567012' THEN '5901234567015' WHEN '5901234999012' THEN '5901234999014' WHEN '5905513002217' THEN '5905513002211' WHEN '5906660102231' THEN '5906660102236' WHEN '5906660102248' THEN '5906660102243' WHEN '5907712000530' THEN '5907712000531' ELSE sku END WHERE sku IN ('5900000120086', '5901234000011', '5901234000028', '5901234000035', '5901234000042', '5901234567012', '5901234999012', '5905513002217', '5906660102231', '5906660102248', '5907712000530');
