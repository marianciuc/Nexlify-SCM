-- DEV ONLY (profile `local`), WS-5 "Analytics and forecast": 104 weeks (130 for the two seasonal products) of direct sales and receipts of the eight
-- Agro-Pol demo products (…020), a year of marketplace orders for two of them, and the Pro plan row of Agro-Pol
-- (no plan is invented for other companies, see "plans" below). No forecast run is
-- seeded: the first one is made by the nightly job or by the button (E2E e16 presses it).
--
-- Repeatable and deterministic: no random(); every quantity is a function of the product and of the week index. Dates
-- hang on the anchor below, so the history always ends with the last complete ISO week before "today"; an integration
-- test pins "today" with `SET nexlify.seed_today = '2026-12-07'` on the connection that runs this file.
--
-- Touches only its own rows: documents 95000000-… (WZ) and 95100000-… (PZ), purchase orders 95300000-…, marketplace
-- orders a5000000-…, and - inserted when absent, never overwritten - the entitlement row of Agro-Pol
-- while its version is still 0 (the first real CompanyEntitlementsChanged wins; two stale rows of an older version of
-- this seed are repaired) and the default settings of Agro-Pol.
--
-- Calibration (decision 4 of the plan). The six required statuses sit on non-seasonal products, so they hold in every
-- month; the seasonal FS-23-500 and CP-ODT-10 take whatever the season gives. "available" is what the Agro-Pol stand
-- held on 2026-12-08 (inventory.batches: on_hand - reserved - blocked; RN-M-100 also has 100 on the sent order
-- ZZ/2026/12/0001, FS-20-500 has no batch). L = lead time in weeks of the last supplier (observed from the receipts
-- below: Dostawca Rolny 7 days, Pak-Serwis 14 days), R = 2 review weeks, O = 12 overstock weeks. d = base weekly demand.
--
--   product      profile                          target       available  d (weekly)        last supplier   L
--   FS-20-500    regular, +1 %/week, no season    ORDER_NOW        0      21 → 59 (now ≈ 59) Pak-Serwis      2.0
--   TP-48-66     large, stable (±1 %)             ORDER_SOON    4 500     2 650              Dostawca Rolny  1.0
--   RN-M-100     intermittent, 30 % of weeks      OK             470 (+100 on order)  63    Dostawca Rolny  1.0
--   CP-PRO-5     lumpy, 1 sale in 10 weeks        OVERSTOCK      480      16.5               Dostawca Rolny  1.0
--   CP-FL-5      sales stopped 20 weeks ago       DEAD            60      30 until then      -               -
--   NO-50-1000   sold only in the last 6 weeks    NO_HISTORY  12 000      800 for 6 weeks    -               -
--   FS-23-500    summer peak 1.8, winter 0.4      free         1 727      100 × index        Dostawca Rolny  1.0
--   CP-ODT-10    winter peak 1.8, summer 0.4      free           150      40 × index         Dostawca Rolny  1.0
--
-- Scale rules used: ORDER_NOW d >= max(20, A / (L - 0.3)); ORDER_SOON d = A / (L + 0.7) with a low variance so that
-- A lies in (ROP, ROP + d]; OK d = 2A / (L + R + O); OVERSTOCK d = A / (2 (L + R + O)). Result of the calibration run
-- (clock 2026-12-07, ForecastSeedCalibrationIT): ORDER_NOW FS-20-500 (d 57.8, ROP 128), ORDER_SOON TP-48-66 (d 2 649,
-- ROP 3 134, 4 500 in (3 134, 5 783]), OK RN-M-100 (SBA, d 60.6, ROP 195, position 570), OVERSTOCK CP-PRO-5 (SBA, LOW,
-- d 17, threshold ~250 < 480), DEAD CP-FL-5, NO_HISTORY NO-50-1000, FS-23-500 SES_SEASONAL. The seasonal products carry
-- 130 weeks, the others 104. Marketplace orders of other origin (k6, E2E) for the same offers add to the demand.
-- On the live stand (2026-12-08) RN-M-100 shows ORDER_NOW, not OK: earlier E2E/k6 runs left 2190 units of real
-- marketplace orders for its offer, which the forecast rightly counts (LUMPY, MA4, d 520). Accepted, stand data is not
-- cleaned; OK is proven by the pinned-date ForecastSeedCalibrationIT. Stand statuses: FS-20-500 ORDER_NOW, TP-48-66
-- ORDER_SOON, CP-PRO-5 OVERSTOCK, CP-FL-5 DEAD, NO-50-1000 NO_HISTORY, RN-M-100 ORDER_NOW, FS-23-500 OVERSTOCK,
-- CP-ODT-10 ORDER_NOW.
--
-- Kafka retention measured on the stand (kafka-configs --describe, topic inventory-events): retention.ms = 604800000
-- (7 days, broker default; the dev broker has no volume). WS-2 events are older, so replaying them cannot be relied on:
-- the stand lives on this seed, and the event replay of the consumer group `analytics-demand` is a bonus.

DELETE FROM order_line_facts WHERE order_id::text LIKE 'a5000000-%';
DELETE FROM order_facts WHERE order_id::text LIKE 'a5000000-%';
DELETE FROM direct_sale_lines WHERE document_id::text LIKE '95000000-%';
DELETE FROM direct_purchase_lines WHERE document_id::text LIKE '95100000-%';

-- ---------------------------------------------------------------------------------------- date anchor
CREATE TEMP TABLE fs_anchor ON COMMIT DROP AS
SELECT today, (date_trunc('week', today::timestamp)::date - 7) AS last_week
FROM (SELECT COALESCE(NULLIF(current_setting('nexlify.seed_today', true), '')::date, current_date) AS today) t;

-- ---------------------------------------------------------------------------------------- products
-- n = profile number of the spec; price / cost = the offer's net price and unit cost of the inventory seed (V900).
CREATE TEMP TABLE fs_products (n INT, product_id UUID, sku TEXT, price NUMERIC, cost NUMERIC) ON COMMIT DROP;
INSERT INTO fs_products VALUES
    (1, '30000000-0000-0000-0000-000000000001', 'FS-23-500',   24.90, 14.80),
    (2, '30000000-0000-0000-0000-000000000012', 'FS-20-500',   21.50, 13.90),
    (3, '30000000-0000-0000-0000-000000000004', 'TP-48-66',     2.95,  1.98),
    (4, '30000000-0000-0000-0000-000000000007', 'RN-M-100',    23.90, 15.20),
    (5, '30000000-0000-0000-0000-000000000008', 'CP-PRO-5',    38.50, 24.60),
    (6, '30000000-0000-0000-0000-000000000009', 'CP-ODT-10',   71.00, 47.00),
    (7, '30000000-0000-0000-0000-000000000010', 'CP-FL-5',     29.90, 28.70),
    (8, '30000000-0000-0000-0000-000000000011', 'NO-50-1000',   0.42,  0.31);

-- ---------------------------------------------------------------------------------------- weekly demand
-- i = 0 is the last complete week, i = 103 the oldest (the seasonal FS-23-500 and CP-ODT-10 go back to i = 129: the
-- seasonal method is backtested on origins with at least 104 weeks of history, so it can only win on 117+ weeks);
-- t = 103 - i runs forward in time. A week's month is the month
-- of its Thursday. exp_q is the smooth expectation (used for receipt sizes), dem the demand of the week, mk the part of
-- it that came through the marketplace (products 1 and 3, last 52 weeks), the rest is sold directly.
CREATE TEMP TABLE fs_demand ON COMMIT DROP AS
WITH w AS (
    SELECT p.n, p.product_id, g.i, 103 - g.i AS t, a.last_week - 7 * g.i AS monday,
           EXTRACT(MONTH FROM a.last_week - 7 * g.i + 3)::int AS m,
           ((g.i * 13 + p.n * 7) % 11) - 5 AS jitter
    FROM fs_products p CROSS JOIN fs_anchor a CROSS JOIN generate_series(0, 129) AS g(i)
    WHERE g.i <= CASE WHEN p.n IN (1, 6) THEN 129 ELSE 103 END
), e AS (
    SELECT w.*,
           CASE w.n
               WHEN 1 THEN 100 * CASE WHEN w.m IN (1, 2, 11, 12) THEN 0.4 WHEN w.m = 3 THEN 0.9
                                      WHEN w.m BETWEEN 4 AND 7 THEN 1.8 WHEN w.m = 8 THEN 1.2
                                      WHEN w.m = 9 THEN 0.9 ELSE 0.7 END
               WHEN 2 THEN 21 * power(1.01, w.t)
               WHEN 3 THEN 2650
               WHEN 4 THEN 63
               WHEN 5 THEN 16.5
               WHEN 6 THEN 40 * CASE WHEN w.m IN (11, 12, 1, 2) THEN 1.8 WHEN w.m BETWEEN 4 AND 7 THEN 0.4 ELSE 1.0 END
               WHEN 7 THEN CASE WHEN w.i >= 20 THEN 30 ELSE 0 END
               WHEN 8 THEN CASE WHEN w.i < 6 THEN 800 ELSE 0 END
           END AS exp_q
    FROM w
), d AS (
    SELECT e.*,
           CASE e.n
               WHEN 4 THEN CASE WHEN (e.i * 7 + 3) % 10 < 3 THEN 150 + ((e.i * 37) % 7) * 20 ELSE 0 END
               WHEN 5 THEN CASE WHEN e.i % 10 = 3
                                THEN (ARRAY[40, 400, 90, 260, 25, 180])[(e.i / 10) % 6 + 1] ELSE 0 END
               WHEN 3 THEN round(e.exp_q * (1 + e.jitter * 0.002))
               ELSE round(e.exp_q * (1 + e.jitter * 0.008))
           END::int AS dem
    FROM e
)
SELECT n, product_id, i, t, monday, m, exp_q, dem,
       CASE WHEN n IN (1, 3) AND i < 52 AND dem > 0 THEN greatest(1, round(dem * 0.1))::int ELSE 0 END AS mk
FROM d;

-- ---------------------------------------------------------------------------------------- direct sales (WZ)
-- One WZ per product and week, Wednesday 11:00 Warsaw, customers = the V914 counterparties in turn.
INSERT INTO direct_sale_lines (document_id, product_id, company_id, counterparty_id, counterparty_name, warehouse_id,
                               document_number, posted_at, quantity, revenue_net, cost_net)
SELECT s.document_id, s.product_id, '00000000-0000-0000-0000-000000000020', s.cp_id, s.cp_name,
       '10000000-0000-0000-0000-000000000002',
       'WZ/' || to_char(s.posted_local, 'YYYY') || '/' || to_char(s.posted_local, 'MM') || '/9'
           || lpad((row_number() OVER (PARTITION BY to_char(s.posted_local, 'YYYY-MM')
                                       ORDER BY s.posted_local, s.n))::text, 3, '0'),
       s.posted_local AT TIME ZONE 'Europe/Warsaw', s.qty,
       round(s.qty * s.price * CASE WHEN s.cp_id::text LIKE '%001' THEN 0.95 ELSE 1 END, 2),
       round(s.qty * s.cost, 2)
FROM (
    SELECT ('95000000-0000-0000-' || lpad(d.n::text, 4, '0') || '-' || lpad(d.i::text, 12, '0'))::uuid AS document_id,
           d.product_id, d.n, p.price, p.cost, d.dem - d.mk AS qty,
           (d.monday + 2)::timestamp + INTERVAL '11 hours' AS posted_local,
           CASE d.i % 2 WHEN 0 THEN '91400000-0000-0000-0000-000000000001'::uuid
                        ELSE '91400000-0000-0000-0000-000000000002'::uuid END AS cp_id,
           CASE d.i % 2 WHEN 0 THEN 'Hurtownia Północ sp. z o.o.' ELSE 'Sklep Nadmorski Anna Lis' END AS cp_name
    FROM fs_demand d JOIN fs_products p ON p.n = d.n
    WHERE d.dem - d.mk > 0
) s;

-- ---------------------------------------------------------------------------------------- marketplace orders
-- Products FS-23-500 and TP-48-66 also sell through the marketplace for 52 weeks (10 % of the week's demand), to
-- Hurtownia Bałtyk and Mega-Trade in turn: both channels on one chart. offer_id = the inventory product id.
INSERT INTO order_facts (order_id, order_number, buyer_company_id, seller_company_id, source, status, status_at,
                         goods_net, submitted_at, paid_at, completed_at, updated_at)
SELECT m.order_id,
       'ZAM/' || to_char(m.at_local, 'YYYY') || '/' || to_char(m.at_local, 'MM') || '/9'
           || lpad((row_number() OVER (PARTITION BY to_char(m.at_local, 'YYYY-MM') ORDER BY m.at_local, m.n))::text,
                   3, '0'),
       m.buyer, '00000000-0000-0000-0000-000000000020', 'CHECKOUT', 'COMPLETED',
       (m.at_local + INTERVAL '5 days') AT TIME ZONE 'Europe/Warsaw',
       round(m.mk * m.price, 2), m.at_local AT TIME ZONE 'Europe/Warsaw',
       (m.at_local + INTERVAL '1 day') AT TIME ZONE 'Europe/Warsaw',
       (m.at_local + INTERVAL '5 days') AT TIME ZONE 'Europe/Warsaw',
       (m.at_local + INTERVAL '5 days') AT TIME ZONE 'Europe/Warsaw'
FROM (
    SELECT ('a5000000-0000-0000-' || lpad(d.n::text, 4, '0') || '-' || lpad(d.i::text, 12, '0'))::uuid AS order_id,
           d.n, d.mk, p.price,
           (d.monday + 2)::timestamp + INTERVAL '14 hours' AS at_local,
           CASE d.i % 2 WHEN 0 THEN '00000000-0000-0000-0000-000000000010'::uuid
                        ELSE '00000000-0000-0000-0000-000000000030'::uuid END AS buyer
    FROM fs_demand d JOIN fs_products p ON p.n = d.n
    WHERE d.mk > 0
) m;

INSERT INTO order_line_facts (order_id, line_key, offer_id, product_id, sku, product_name, quantity, unit,
                              unit_price_net, line_net, cogs_net)
SELECT ('a5000000-0000-0000-' || lpad(d.n::text, 4, '0') || '-' || lpad(d.i::text, 12, '0'))::uuid, 'L1',
       d.product_id::text, d.product_id::text, p.sku, p.sku, d.mk, 'szt.', p.price,
       round(d.mk * p.price, 2), round(d.mk * p.cost, 2)
FROM fs_demand d JOIN fs_products p ON p.n = d.n
WHERE d.mk > 0;

-- ---------------------------------------------------------------------------------------- receipts (PZ)
-- Products 1-6 are received every 3-5 weeks, r = 0 the latest receipt. Dostawca Rolny delivers in 7 days (6-8),
-- Pak-Serwis in 14 (13-15) and is 3-5 % cheaper; prices rise 8 % over the two years. The latest receipt of FS-20-500 is
-- Pak-Serwis, of every other product Dostawca Rolny. One purchase order per receipt, sent 5-16 days before it.
CREATE TEMP TABLE fs_receipts ON COMMIT DROP AS
WITH RECURSIVE pz (n, r, i) AS (
    SELECT n, 0, 1 + n % 3 FROM fs_products WHERE n BETWEEN 1 AND 6
    UNION ALL
    SELECT n, r + 1, i + 3 + (r * 7 + n) % 3 FROM pz WHERE i + 3 + (r * 7 + n) % 3 <= 103
), r AS (
    SELECT pz.n, pz.r, pz.i, 3 + (pz.r * 7 + pz.n) % 3 AS gap,
           (pz.n = 2) = (pz.r % 2 = 0) AS pak
    FROM pz
)
SELECT r.n, r.r, r.i, r.pak, d.product_id, d.t,
       greatest(1, round(r.gap * d.exp_q))::int AS qty,
       (CASE WHEN r.pak THEN 14 ELSE 7 END)
           + (ARRAY[0, 0, -1, 1, 0, 0, 1, -1, 0, 0])[(r.r / 2) % 10 + 1] AS lead_days,
       (d.monday + 1)::timestamp + INTERVAL '9 hours' AS posted_local,
       p.cost * (1 + 0.08 * d.t / 103.0)
           * CASE WHEN r.pak THEN 1 - (0.03 + 0.01 * (r.r % 3)) ELSE 1 END AS unit_price
FROM r JOIN fs_demand d ON d.n = r.n AND d.i = r.i JOIN fs_products p ON p.n = r.n;

INSERT INTO direct_purchase_lines (document_id, product_id, company_id, supplier_id, supplier_name, warehouse_id,
                                   document_number, purchase_order_id, purchase_order_number, order_date, sent_at,
                                   expected_date, posted_at, quantity, amount_net)
SELECT ('95100000-0000-0000-' || lpad(x.n::text, 4, '0') || '-' || lpad(x.r::text, 12, '0'))::uuid, x.product_id,
       '00000000-0000-0000-0000-000000000020',
       CASE WHEN x.pak THEN '91700000-0000-0000-0000-000000000001'::uuid
            ELSE '91400000-0000-0000-0000-000000000003'::uuid END,
       CASE WHEN x.pak THEN 'Pak-Serwis sp. z o.o.' ELSE 'Dostawca Rolny sp. z o.o.' END,
       '10000000-0000-0000-0000-000000000002',
       'PZ/' || to_char(x.posted_local, 'YYYY') || '/' || to_char(x.posted_local, 'MM') || '/9'
           || lpad((row_number() OVER (PARTITION BY to_char(x.posted_local, 'YYYY-MM')
                                       ORDER BY x.posted_local, x.n))::text, 3, '0'),
       ('95300000-0000-0000-' || lpad(x.n::text, 4, '0') || '-' || lpad(x.r::text, 12, '0'))::uuid,
       'ZZ/' || to_char(x.order_local, 'YYYY') || '/' || to_char(x.order_local, 'MM') || '/9'
           || lpad((row_number() OVER (PARTITION BY to_char(x.order_local, 'YYYY-MM')
                                       ORDER BY x.order_local, x.n))::text, 3, '0'),
       x.order_local::date, (x.order_local + INTERVAL '8 hours') AT TIME ZONE 'Europe/Warsaw',
       x.order_local::date + CASE WHEN x.pak THEN 14 ELSE 7 END,
       x.posted_local AT TIME ZONE 'Europe/Warsaw', x.qty, round(x.qty * x.unit_price, 2)
FROM (SELECT f.*, (f.posted_local::date - f.lead_days)::timestamp AS order_local FROM fs_receipts f) x;

-- ---------------------------------------------------------------------------------------- plans
-- Analytics never invents a plan: users subscribes every demo company to MAGAZYN_PRO (R__users_demo_seed, V13) and the
-- V5 backfill gives the SELL companies the same, version 0; a real CompanyEntitlementsChanged (version >= 1) wins.
-- This seed only makes sure Agro-Pol (the owner of the demo history) has the Pro row, and repairs rows an earlier
-- version of this seed wrote for Mega-Trade (MAGAZYN) and Hurtownia Baltyk (START): version 0 and not Pro -> Pro.
-- The lock screen is demonstrated by a real plan change through the WS-0 API, not by seed data.
INSERT INTO company_entitlements (company_id, plan, modules, features, max_warehouses, max_users,
                                  max_documents_per_month, version, updated_at)
VALUES ('00000000-0000-0000-0000-000000000020', 'MAGAZYN_PRO', 'MARKET', 'API,BIN_LOCATIONS,FORECAST', NULL, 10, NULL, 0, now())
ON CONFLICT (company_id) DO UPDATE SET
    plan = EXCLUDED.plan, modules = EXCLUDED.modules, features = EXCLUDED.features,
    max_warehouses = EXCLUDED.max_warehouses, max_users = EXCLUDED.max_users,
    max_documents_per_month = EXCLUDED.max_documents_per_month, updated_at = EXCLUDED.updated_at
WHERE company_entitlements.version = 0;

UPDATE company_entitlements
SET plan = 'MAGAZYN_PRO', modules = 'MARKET', features = 'API,BIN_LOCATIONS,FORECAST', max_warehouses = NULL,
    max_users = 10, max_documents_per_month = NULL, updated_at = now()
WHERE company_id IN ('00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000030')
  AND version = 0 AND plan <> 'MAGAZYN_PRO';

INSERT INTO forecast_settings (company_id, updated_at)
VALUES ('00000000-0000-0000-0000-000000000020', now())
ON CONFLICT (company_id) DO NOTHING;
