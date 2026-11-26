-- Dev-only (profile local), F-41: align the rfq directory / catalog projections with the canonical demo identity of the
-- users seed (backend/README.md "Canonical demo identity") and give the mirrored inventory GTINs a valid GS1 check
-- digit. V900 (Java) and V901 are already applied, so they are corrected here. Keyed by id / old value, idempotent;
-- also fixes rows projected during earlier E2E runs.

-- name = legal_name as users publishes it in Company* events (payload `name`); HQ city; NIP checksum-valid.
UPDATE companies SET name = 'Nexlify Platform sp. z o.o.', legal_name = 'Nexlify Platform sp. z o.o.', city = 'Szczecin',
       nip = '5252812355', updated_at = now()
WHERE id = '00000000-0000-0000-0000-000000000001';
-- default delivery location = users company_locations of …0010 / …0030
UPDATE companies SET name = 'Hurtownia Bałtyk sp. z o.o.', legal_name = 'Hurtownia Bałtyk sp. z o.o.', city = 'Gdańsk',
       nip = '5833012343', location_id = '20000000-0000-0000-0000-000000000011', location_name = 'Magazyn główny Gdańsk',
       location_address = 'ul. Elbląska 61', location_city = '80-718 Gdańsk', updated_at = now()
WHERE id = '00000000-0000-0000-0000-000000000010';
UPDATE companies SET name = 'Agro-Pol S.A.', legal_name = 'Agro-Pol S.A.', city = 'Szczecin', nip = '7122903451',
       updated_at = now()
WHERE id = '00000000-0000-0000-0000-000000000020';
UPDATE companies SET name = 'Mega-Trade sp. z o.o.', legal_name = 'Mega-Trade sp. z o.o.', city = 'Poznań',
       nip = '7781405674', location_id = '20000000-0000-0000-0000-000000000031', location_name = 'Centrum dystrybucyjne Poznań',
       location_address = 'ul. Głogowska 210', location_city = '60-104 Poznań', updated_at = now()
WHERE id = '00000000-0000-0000-0000-000000000030';

UPDATE catalog_products SET gtin = CASE gtin WHEN '5900000120086' THEN '5900000120089' WHEN '5901234000011' THEN '5901234000017' WHEN '5901234000028' THEN '5901234000024' WHEN '5901234000035' THEN '5901234000031' WHEN '5901234000042' THEN '5901234000048' WHEN '5901234567012' THEN '5901234567015' WHEN '5901234999012' THEN '5901234999014' WHEN '5905513002217' THEN '5905513002211' WHEN '5906660102231' THEN '5906660102236' WHEN '5906660102248' THEN '5906660102243' WHEN '5907712000530' THEN '5907712000531' ELSE gtin END, updated_at = now() WHERE gtin IN ('5900000120086', '5901234000011', '5901234000028', '5901234000035', '5901234000042', '5901234567012', '5901234999012', '5905513002217', '5906660102231', '5906660102248', '5907712000530');

-- Tender / award documents embed the catalog GTINs and the buyer's delivery location.
UPDATE rfqs SET doc = (regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(doc::text, '(?<![0-9])5900000120086(?![0-9])', '5900000120089', 'g'), '(?<![0-9])5901234000011(?![0-9])', '5901234000017', 'g'), '(?<![0-9])5901234000028(?![0-9])', '5901234000024', 'g'), '(?<![0-9])5901234000035(?![0-9])', '5901234000031', 'g'), '(?<![0-9])5901234000042(?![0-9])', '5901234000048', 'g'), '(?<![0-9])5901234567012(?![0-9])', '5901234567015', 'g'), '(?<![0-9])5901234999012(?![0-9])', '5901234999014', 'g'), '(?<![0-9])5905513002217(?![0-9])', '5905513002211', 'g'), '(?<![0-9])5906660102231(?![0-9])', '5906660102236', 'g'), '(?<![0-9])5906660102248(?![0-9])', '5906660102243', 'g'), '(?<![0-9])5907712000530(?![0-9])', '5907712000531', 'g'))::jsonb
WHERE doc::text ~ '(?<![0-9])(5900000120086|5901234000011|5901234000028|5901234000035|5901234000042|5901234567012|5901234999012|5905513002217|5906660102231|5906660102248|5907712000530)(?![0-9])';
UPDATE awards SET doc = (regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(doc::text, '(?<![0-9])5900000120086(?![0-9])', '5900000120089', 'g'), '(?<![0-9])5901234000011(?![0-9])', '5901234000017', 'g'), '(?<![0-9])5901234000028(?![0-9])', '5901234000024', 'g'), '(?<![0-9])5901234000035(?![0-9])', '5901234000031', 'g'), '(?<![0-9])5901234000042(?![0-9])', '5901234000048', 'g'), '(?<![0-9])5901234567012(?![0-9])', '5901234567015', 'g'), '(?<![0-9])5901234999012(?![0-9])', '5901234999014', 'g'), '(?<![0-9])5905513002217(?![0-9])', '5905513002211', 'g'), '(?<![0-9])5906660102231(?![0-9])', '5906660102236', 'g'), '(?<![0-9])5906660102248(?![0-9])', '5906660102243', 'g'), '(?<![0-9])5907712000530(?![0-9])', '5907712000531', 'g'))::jsonb
WHERE doc::text ~ '(?<![0-9])(5900000120086|5901234000011|5901234000028|5901234000035|5901234000042|5901234567012|5901234999012|5905513002217|5906660102231|5906660102248|5907712000530)(?![0-9])';
UPDATE rfqs SET doc = jsonb_set(doc, '{deliveryLocationId}', '"20000000-0000-0000-0000-000000000011"')
WHERE buyer_company_id = '00000000-0000-0000-0000-000000000010' AND doc->>'deliveryLocationId' = 'loc-main';
UPDATE rfqs SET doc = jsonb_set(doc, '{deliveryLocationId}', '"20000000-0000-0000-0000-000000000031"')
WHERE buyer_company_id = '00000000-0000-0000-0000-000000000030' AND doc->>'deliveryLocationId' = 'loc-mt-main';
