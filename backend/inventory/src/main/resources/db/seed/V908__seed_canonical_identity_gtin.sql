-- Dev-only (profile local), F-41: align inventory with the canonical demo identity of the users seed
-- (backend/README.md "Canonical demo identity") and give every seeded GTIN a valid GS1 check digit.
-- V900–V907 are already applied (checksums), so they are corrected here instead of edited. Every statement is keyed by
-- id / company id / old value and converges on re-run; it also fixes rows written by earlier E2E runs.

-- ------------------------------------------------------------------ sellers / buyers (= users companies)
UPDATE seller_profiles SET name = 'Agro-Pol S.A.', city = 'Szczecin', nip = '7122903451', updated_at = now()
WHERE company_id = '00000000-0000-0000-0000-000000000020';
UPDATE seller_profiles SET name = 'Mega-Trade sp. z o.o.', city = 'Poznań', nip = '7781405674', updated_at = now()
WHERE company_id = '00000000-0000-0000-0000-000000000030';
UPDATE pricing_buyers SET name = 'Hurtownia Bałtyk sp. z o.o.' WHERE company_id = '00000000-0000-0000-0000-000000000010';
UPDATE pricing_buyers SET name = 'Mega-Trade sp. z o.o.' WHERE company_id = '00000000-0000-0000-0000-000000000030';
UPDATE price_contracts SET buyer_name = 'Hurtownia Bałtyk sp. z o.o.' WHERE buyer_company_id = '00000000-0000-0000-0000-000000000010';
UPDATE price_contracts SET buyer_name = 'Mega-Trade sp. z o.o.' WHERE buyer_company_id = '00000000-0000-0000-0000-000000000030';
-- signatories = users of Agro-Pol (sales manager) and Hurtownia Bałtyk (owner / purchaser)
UPDATE price_contracts SET signed_by = 'Anna Zielińska · Marek Bałtycki' WHERE id = '62000000-0000-0000-0000-000000000001';
UPDATE price_contracts SET signed_by = 'Anna Zielińska · Joanna Wiśniewska' WHERE id = '62000000-0000-0000-0000-000000000002';

-- ------------------------------------------------------------------ warehouses (= logistic pickup points)
UPDATE warehouses SET address = 'ul. Gdańska 14, 70-660 Szczecin' WHERE id = '10000000-0000-0000-0000-000000000001';
UPDATE warehouses SET address = 'ul. Annopol 3, 03-236 Warszawa' WHERE id = '10000000-0000-0000-0000-000000000002';
UPDATE warehouses SET address = 'ul. Gołężycka 27, 60-357 Poznań' WHERE id = '10000000-0000-0000-0000-000000000003';
UPDATE warehouses SET address = 'ul. Elbląska 66, 80-761 Gdańsk' WHERE id = '10000000-0000-0000-0000-000000000004';
UPDATE warehouses SET address = 'ul. Półłanki 18, 30-740 Kraków' WHERE id = '10000000-0000-0000-0000-000000000005';
UPDATE warehouses SET address = 'ul. Pyrzycka 50, 73-110 Stargard' WHERE id = '00000000-0000-0000-0002-000000000020';
-- GDY1 used Hurtownia Bałtyk's own Gdynia branch address (users location …0012, ul. Hutnicza 40)
UPDATE warehouses SET address = 'ul. Kwiatkowskiego 8, 81-127 Gdynia' WHERE id = '00000000-0000-0000-0002-000000000030';

-- Seeded orders of Hurtownia Bałtyk are delivered to its main warehouse in Gdańsk (users location …0011).
UPDATE fulfilment_orders SET delivery_city = 'Gdańsk'
WHERE order_id IN ('00000000-0000-0000-00a0-000000000004', '00000000-0000-0000-00a0-000000000011');

-- The Nexlify demo driver is users …0008 Damian Wilk (logistic drivers / trips use the same name).
UPDATE stock_transfers SET driver_name = 'Damian Wilk' WHERE driver_name = 'Tomasz Mazur';
UPDATE dock_bookings SET driver_name = 'Damian Wilk' WHERE driver_name = 'Tomasz Mazur';

-- ------------------------------------------------------------------ GTINs (GS1 mod-10 check digit)
-- Duplicates that were MERGED keep their survivor's GTIN (…008 → …007, …106 → …015): the live-GTIN unique index
-- only covers PROVISIONAL / ACTIVE / DISCONTINUED products.
UPDATE master_products m SET gtin = v.gtin
FROM (VALUES ('20000000-0000-0000-0000-000000000002'::uuid, '5901234567015'),
       ('20000000-0000-0000-0000-000000000003'::uuid, '5905513002211'),
       ('20000000-0000-0000-0000-000000000004'::uuid, '5900000120089'),
       ('20000000-0000-0000-0000-000000000005'::uuid, '5906660102236'),
       ('20000000-0000-0000-0000-000000000008'::uuid, '5907712000531'),
       ('20000000-0000-0000-0000-000000000009'::uuid, '5901234999014'),
       ('20000000-0000-0000-0000-000000000015'::uuid, '5906660102243'),
       ('20000000-0000-0000-0000-000000000106'::uuid, '5906660102243'),
       ('20000000-0000-0000-0000-000000000201'::uuid, '5901234000017'),
       ('20000000-0000-0000-0000-000000000202'::uuid, '5901234000024'),
       ('20000000-0000-0000-0000-000000000203'::uuid, '5901234000031'),
       ('20000000-0000-0000-0000-000000000204'::uuid, '5901234000048')) AS v(id, gtin)
WHERE m.id = v.id AND m.gtin IS DISTINCT FROM v.gtin;
UPDATE product_proposals SET gtin = CASE gtin WHEN '5900000120086' THEN '5900000120089' WHEN '5901234000011' THEN '5901234000017' WHEN '5901234000028' THEN '5901234000024' WHEN '5901234000035' THEN '5901234000031' WHEN '5901234000042' THEN '5901234000048' WHEN '5901234567012' THEN '5901234567015' WHEN '5901234999012' THEN '5901234999014' WHEN '5905513002217' THEN '5905513002211' WHEN '5906660102231' THEN '5906660102236' WHEN '5906660102248' THEN '5906660102243' WHEN '5907712000530' THEN '5907712000531' ELSE gtin END WHERE gtin IN ('5900000120086', '5901234000011', '5901234000028', '5901234000035', '5901234000042', '5901234567012', '5901234999012', '5905513002217', '5906660102231', '5906660102248', '5907712000530');
UPDATE stock_document_lines SET gtin = CASE gtin WHEN '5900000120086' THEN '5900000120089' WHEN '5901234000011' THEN '5901234000017' WHEN '5901234000028' THEN '5901234000024' WHEN '5901234000035' THEN '5901234000031' WHEN '5901234000042' THEN '5901234000048' WHEN '5901234567012' THEN '5901234567015' WHEN '5901234999012' THEN '5901234999014' WHEN '5905513002217' THEN '5905513002211' WHEN '5906660102231' THEN '5906660102236' WHEN '5906660102248' THEN '5906660102243' WHEN '5907712000530' THEN '5907712000531' ELSE gtin END WHERE gtin IN ('5900000120086', '5901234000011', '5901234000028', '5901234000035', '5901234000042', '5901234567012', '5901234999012', '5905513002217', '5906660102231', '5906660102248', '5907712000530');
