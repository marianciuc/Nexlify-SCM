-- Local demo data (profile `local` only): carrier = Nexlify Platform (…0001, CARRY), seller warehouses of Agro-Pol
-- (…0020) and Mega-Trade (…0030) with the inventory seed ids, buyer Hurtownia Bałtyk (…0010). Dates are relative to
-- the day the seed runs: a pool for tomorrow, an approved trip of today for driver@nexlify.pl, one approved run
-- and a completed trip last week (reports). Idempotent (ON CONFLICT (id) DO NOTHING).

-- ---------------------------------------------------------------- depots, fleet, drivers
INSERT INTO depots (id, carrier_company_id, code, name, address, lat, lng) VALUES
 ('51000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001', 'SZC1', 'SZC1 · Szczecin', 'ul. Gdańska 14, 70-660 Szczecin', 53.4129, 14.5869),
 ('51000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001', 'WAW1', 'WAW1 · Warszawa', 'ul. Annopol 4, 03-236 Warszawa', 52.3069, 21.0333),
 ('51000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000001', 'POZ1', 'POZ1 · Poznań', 'ul. Głogowska 218, 60-104 Poznań', 52.3842, 16.8754),
 -- northern base: the demo buyers (Hurtownia Bałtyk) are in the Tricity, out of a 10 h round trip from SZC1/WAW1/POZ1
 ('51000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000001', 'GDA1', 'GDA1 · Gdańsk', 'ul. Elbląska 70, 80-761 Gdańsk', 54.3712, 18.6731)
ON CONFLICT (id) DO NOTHING;

INSERT INTO vehicles (id, slug, carrier_company_id, plate, type_code, description, depot_code, status, service_until, odometer_km) VALUES
 ('52000000-0000-0000-0000-000000000001', 'zs-4521k', '00000000-0000-0000-0000-000000000001', 'ZS 4521K', 'SEMI_13_6', 'ciągnik + naczepa', 'SZC1', 'AVAILABLE', NULL, 412300),
 ('52000000-0000-0000-0000-000000000002', 'wgm-2210p', '00000000-0000-0000-0000-000000000001', 'WGM 2210P', 'TRUCK_12T', 'solówka 12 t', 'WAW1', 'AVAILABLE', NULL, 188400),
 ('52000000-0000-0000-0000-000000000003', 'wpi-4410k', '00000000-0000-0000-0000-000000000001', 'WPI 4410K', 'VAN_3_5T', 'bus 3,5 t', 'WAW1', 'AVAILABLE', NULL, 96500),
 ('52000000-0000-0000-0000-000000000004', 'wx-7731c', '00000000-0000-0000-0000-000000000001', 'WX 7731C', 'TRUCK_12T', 'solówka 12 t', 'WAW1', 'SERVICE', CURRENT_DATE + 3, 201000),
 ('52000000-0000-0000-0000-000000000005', 'kr-9902a', '00000000-0000-0000-0000-000000000001', 'KR 9902A', 'SEMI_13_6', 'ciągnik + naczepa', 'SZC1', 'AVAILABLE', NULL, 356000),
 ('52000000-0000-0000-0000-000000000006', 'wgm-5520k', '00000000-0000-0000-0000-000000000001', 'WGM 5520K', 'SEMI_13_6', 'ciągnik + naczepa', 'WAW1', 'AVAILABLE', NULL, 298000),
 ('52000000-0000-0000-0000-000000000007', 'po-7731c', '00000000-0000-0000-0000-000000000001', 'PO 7731C', 'VAN_3_5T', 'bus 3,5 t', 'POZ1', 'AVAILABLE', NULL, 74200),
 ('52000000-0000-0000-0000-000000000008', 'gd-1180t', '00000000-0000-0000-0000-000000000001', 'GD 1180T', 'TRUCK_12T', 'solówka 12 t', 'POZ1', 'AVAILABLE', NULL, 143900),
 ('52000000-0000-0000-0000-000000000009', 'wz-3307m', '00000000-0000-0000-0000-000000000001', 'WZ 3307M', 'TRUCK_12T', 'solówka 12 t', 'WAW1', 'AVAILABLE', NULL, 167700),
 ('52000000-0000-0000-0000-000000000010', 'gd-2045v', '00000000-0000-0000-0000-000000000001', 'GD 2045V', 'VAN_3_5T', 'bus 3,5 t', 'GDA1', 'AVAILABLE', NULL, 61800),
 ('52000000-0000-0000-0000-000000000011', 'gd-5512t', '00000000-0000-0000-0000-000000000001', 'GD 5512T', 'TRUCK_12T', 'solówka 12 t', 'GDA1', 'AVAILABLE', NULL, 132400)
ON CONFLICT (id) DO NOTHING;

-- driver@nexlify.pl (users seed id …0008, Damian Wilk) is the demo DRIVER account bound to `drv-mazur` (slug kept for URLs); other drivers bind by e-mail on first use.
INSERT INTO drivers (id, slug, carrier_company_id, user_id, name, phone, email, depot_code, status) VALUES
 ('53000000-0000-0000-0000-000000000001', 'drv-mazur', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000008', 'Damian Wilk', '+48 600 100 008', 'driver@nexlify.pl', 'GDA1', 'ACTIVE'),
 ('53000000-0000-0000-0000-000000000002', 'drv-krawczyk', '00000000-0000-0000-0000-000000000001', NULL, 'Adam Krawczyk', '+48 602 118 744', 'a.krawczyk@nexlify.pl', 'WAW1', 'ACTIVE'),
 ('53000000-0000-0000-0000-000000000003', 'drv-wojcik', '00000000-0000-0000-0000-000000000001', NULL, 'Piotr Wójcik', '+48 605 330 912', 'p.wojcik@nexlify.pl', 'WAW1', 'ACTIVE'),
 ('53000000-0000-0000-0000-000000000004', 'drv-kaczmarek', '00000000-0000-0000-0000-000000000001', NULL, 'Marcin Kaczmarek', '+48 698 004 221', 'm.kaczmarek@nexlify.pl', 'POZ1', 'INVITED'),
 ('53000000-0000-0000-0000-000000000005', 'drv-kowalczyk', '00000000-0000-0000-0000-000000000001', NULL, 'Jan Kowalczyk', '+48 603 220 118', 'j.kowalczyk@nexlify.pl', 'POZ1', 'ACTIVE'),
 ('53000000-0000-0000-0000-000000000006', 'drv-zielinski', '00000000-0000-0000-0000-000000000001', NULL, 'Marek Zieliński', '+48 604 771 002', 'm.zielinski@nexlify.pl', 'SZC1', 'ACTIVE')
ON CONFLICT DO NOTHING;

INSERT INTO planning_params (carrier_company_id, time_limit_s, depot, vehicle_types, include_backhauls) VALUES
 ('00000000-0000-0000-0000-000000000001', 20, 'SZC1+WAW1+POZ1+GDA1', 'SEMI,TRUCK,VAN', true)
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- pickup points (= inventory warehouses) and profiles
INSERT INTO pickup_points (warehouse_id, owner_company_id, code, company_name, address, lat, lng, window_from, window_to, dock_count, auto_ready) VALUES
 ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'SZC1', 'Agro-Pol', 'ul. Gdańska 14, 70-660 Szczecin', 53.4106, 14.5853, '06:00', '18:00', 4, false),
 ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', 'WAW1', 'Agro-Pol', 'ul. Annopol 3, 03-236 Warszawa', 52.3081, 21.0234, '07:00', '18:00', 2, false),
 ('10000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000020', 'POZ1', 'Agro-Pol', 'ul. Gołężycka 27, 60-357 Poznań', 52.4421, 16.9423, '06:00', '18:00', 2, false),
 ('10000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000030', 'GDA1', 'Mega-Trade', 'ul. Elbląska 66, 80-761 Gdańsk', 54.3708, 18.6729, '06:00', '18:00', 3, false),
 ('10000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000030', 'KRK1', 'Mega-Trade', 'ul. Półłanki 18, 30-740 Kraków', 50.0275, 20.0167, '07:00', '18:00', 2, false)
ON CONFLICT DO NOTHING;

INSERT INTO product_load_profiles (product_id, seller_company_id, packaging) VALUES
 ('20000000-0000-0000-0000-000000000001', NULL, '[{"level":"UNIT","unitsPerLevel":1,"lengthMm":500,"widthMm":100,"heightMm":100,"grossWeightKg":1.06},{"level":"CARTON","unitsPerLevel":6,"lengthMm":510,"widthMm":310,"heightMm":210,"grossWeightKg":6.36},{"level":"PALLET","unitsPerLevel":240,"palletType":"EUR","lengthMm":1200,"widthMm":800,"heightMm":1400,"grossWeightKg":590,"stackable":true,"maxStackLayers":2}]'),
 ('20000000-0000-0000-0000-000000000002', NULL, '[{"level":"UNIT","unitsPerLevel":1,"lengthMm":110,"widthMm":110,"heightMm":50,"grossWeightKg":0.26},{"level":"CARTON","unitsPerLevel":36,"lengthMm":390,"widthMm":290,"heightMm":220,"grossWeightKg":9.36},{"level":"PALLET","unitsPerLevel":2160,"palletType":"EUR","lengthMm":1200,"widthMm":800,"heightMm":1500,"grossWeightKg":560,"stackable":true,"maxStackLayers":2}]'),
 ('20000000-0000-0000-0000-000000000003', NULL, '[{"level":"UNIT","unitsPerLevel":1,"lengthMm":600,"widthMm":400,"heightMm":400,"grossWeightKg":0.9},{"level":"CARTON","unitsPerLevel":20,"lengthMm":600,"widthMm":400,"heightMm":200,"grossWeightKg":18},{"level":"PALLET","unitsPerLevel":400,"palletType":"EUR","lengthMm":1200,"widthMm":800,"heightMm":1800,"grossWeightKg":360,"stackable":false,"maxStackLayers":1}]')
ON CONFLICT DO NOTHING;

-- ---------------------------------------------------------------- pool for tomorrow (READY_FOR_PLANNING) + waiting
INSERT INTO shipments (id, number, kind, order_id, order_number, seller_company_id, buyer_company_id, carrier_company_id, warehouse_id,
                       sender_name, receiver_name, pickup_address, pickup_lat, pickup_lng, dropoff_address, dropoff_city, dropoff_lat, dropoff_lng,
                       window_from, window_to, pool_date, weight_kg, volume_m3, floor_units, ldm, hu_count, max_hu_length_mm, max_hu_height_mm,
                       status, risk, solo_cost) VALUES
 ('54000000-0000-0000-0000-000000000088', 'DST/2026/11/0088', 'ORDER', '55000000-0000-0000-0000-000000000088', 'ZAM/2026/11/0143', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Gdańska 14, 70-660 Szczecin', 53.4106, 14.5853, 'ul. Szczecińska 30, 73-110 Stargard', 'Stargard', 53.3367, 15.0499,
  ((CURRENT_DATE + 1) + time '10:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '16:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 1180, 3.84, 20, 0.8, 2, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', NULL),
 ('54000000-0000-0000-0000-000000000091', 'DST/2026/11/0091', 'ORDER', '55000000-0000-0000-0000-000000000091', 'ZAM/2026/11/0146', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Annopol 3, 03-236 Warszawa', 52.3081, 21.0234, 'ul. Szyszkowa 35, 02-285 Warszawa', 'Warszawa', 52.1951, 20.9384,
  ((CURRENT_DATE + 1) + time '09:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '13:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 590, 1.34, 10, 0.4, 1, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', NULL),
 ('54000000-0000-0000-0000-000000000094', 'DST/2026/11/0094', 'ORDER', '55000000-0000-0000-0000-000000000094', 'ZAM/2026/11/0149', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Annopol 3, 03-236 Warszawa', 52.3081, 21.0234, 'ul. Sienkiewicza 4, 05-825 Grodzisk Mazowiecki', 'Grodzisk Mazowiecki', 52.1094, 20.6311,
  ((CURRENT_DATE + 1) + time '10:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '15:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 1120, 2.69, 20, 0.8, 2, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', NULL),
 ('54000000-0000-0000-0000-000000000093', 'DST/2026/11/0093', 'ORDER', '55000000-0000-0000-0000-000000000093', 'ZAM/2026/11/0148', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Annopol 3, 03-236 Warszawa', 52.3081, 21.0234, 'ul. Puławska 42, 05-500 Piaseczno', 'Piaseczno', 52.0730, 21.0236,
  ((CURRENT_DATE + 1) + time '11:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '16:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 590, 1.34, 10, 0.4, 1, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', NULL),
 ('54000000-0000-0000-0000-000000000095', 'DST/2026/11/0095', 'ORDER', '55000000-0000-0000-0000-000000000095', 'ZAM/2026/11/0150', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000003',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Gołężycka 27, 60-357 Poznań', 52.4421, 16.9423, 'ul. Ogrodowa 12, 99-300 Kutno', 'Kutno', 52.2306, 19.3641,
  ((CURRENT_DATE + 1) + time '11:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '17:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 590, 1.34, 10, 0.4, 1, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', NULL),
 ('54000000-0000-0000-0000-000000000097', 'DST/2026/11/0097', 'ORDER', '55000000-0000-0000-0000-000000000097', 'ZAM/2026/11/0152', '00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000005',
  'Mega-Trade', 'Hurtownia Bałtyk', 'ul. Półłanki 18, 30-740 Kraków', 50.0275, 20.0167, 'ul. Słowackiego 5, 40-094 Katowice', 'Katowice', 50.2649, 19.0238,
  ((CURRENT_DATE + 1) + time '09:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '15:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 1680, 4.03, 30, 1.2, 3, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', NULL),
 ('54000000-0000-0000-0000-000000000096', 'DST/2026/11/0096', 'ORDER', '55000000-0000-0000-0000-000000000096', 'ZAM/2026/11/0151', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000002',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Annopol 3, 03-236 Warszawa', 52.3081, 21.0234, 'ul. Kolejowa 5, 05-800 Pruszków', 'Pruszków', 52.1706, 20.8119,
  ((CURRENT_DATE + 1) + time '12:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '16:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 180, 0.4, 3, 0.1, 1, 600, 600, 'AWAITING_READINESS', 'HIGH', NULL)
ON CONFLICT (id) DO NOTHING;

-- Transfers between the seller's warehouses (backhauls, SCR-414).
INSERT INTO shipments (id, number, kind, order_id, order_number, seller_company_id, buyer_company_id, carrier_company_id, warehouse_id,
                       sender_name, receiver_name, pickup_address, pickup_lat, pickup_lng, dropoff_address, dropoff_city, dropoff_lat, dropoff_lng,
                       window_from, window_to, pool_date, weight_kg, volume_m3, floor_units, ldm, hu_count, max_hu_length_mm, max_hu_height_mm,
                       status, risk, solo_cost, carry_over) VALUES
 ('54000000-0000-0000-0000-000000000098', 'DST/2026/11/0098', 'TRANSFER', NULL, 'MM/2026/11/0019', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
  'Agro-Pol · SZC1', 'Agro-Pol · WAW1', 'ul. Gdańska 14, 70-660 Szczecin', 53.4106, 14.5853, 'ul. Annopol 3, 03-236 Warszawa', 'Warszawa', 52.3081, 21.0234,
  ((CURRENT_DATE + 1) + time '08:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '17:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 1180, 2.69, 20, 0.8, 2, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', 1610.00, 0),
 ('54000000-0000-0000-0000-000000000099', 'DST/2026/11/0099', 'TRANSFER', NULL, 'MM/2026/11/0021', '00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000005',
  'Mega-Trade · KRK1', 'Mega-Trade · GDA1', 'ul. Półłanki 18, 30-740 Kraków', 50.0275, 20.0167, 'ul. Elbląska 66, 80-761 Gdańsk', 'Gdańsk', 54.3708, 18.6729,
  ((CURRENT_DATE + 1) + time '08:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '12:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 7200, 16.0, 120, 4.8, 12, 1200, 1400, 'READY_FOR_PLANNING', 'LOW', 3920.00, 2)
ON CONFLICT (id) DO NOTHING;

-- SSCC of a seeded handling unit: AI `00` + extension 3 + GS1 company prefix 5901234 + serial reference
-- 9 · shipment number (5 digits) · HU seq (3 digits) + GS1 mod-10 check digit (weights 3,1,3,… from the right).
-- Seed serials start with 9, the runtime generator (Sscc.of, sequence `sscc` from 1001) never reaches that range.
CREATE OR REPLACE FUNCTION pg_temp.seed_sscc(shipment_number text, seq int) RETURNS text LANGUAGE sql IMMUTABLE AS $$
    SELECT '00' || b.body || ((10 - (SELECT sum(substr(b.body, i, 1)::int * CASE WHEN i % 2 = 1 THEN 3 ELSE 1 END)
                                     FROM generate_series(1, 17) i) % 10) % 10)::text
    FROM (SELECT '35901234' || '9' || lpad(right(shipment_number, 4), 5, '0') || lpad(seq::text, 3, '0') AS body) b
$$;

-- Handling units: n EUR pallets per shipment (SSCC: pg_temp.seed_sscc above).
INSERT INTO shipment_handling_units (id, shipment_id, seq, sscc, kind, length_mm, width_mm, height_mm, weight_kg, stackable, locked)
SELECT md5('hu-' || s.id::text || '-' || g)::uuid, s.id, g,
       pg_temp.seed_sscc(s.number, g),
       CASE WHEN s.hu_count = 1 AND s.weight_kg < 200 THEN 'PARCELS' ELSE 'EUR' END,
       CASE WHEN s.hu_count = 1 AND s.weight_kg < 200 THEN 600 ELSE 1200 END,
       CASE WHEN s.hu_count = 1 AND s.weight_kg < 200 THEN 400 ELSE 800 END,
       CASE WHEN s.hu_count = 1 AND s.weight_kg < 200 THEN 600 ELSE 1400 END,
       round((s.weight_kg / s.hu_count)::numeric, 1), false, false
FROM shipments s, generate_series(1, s.hu_count) g
WHERE s.id::text LIKE '54000000-%'
ON CONFLICT (id) DO NOTHING;

-- ---------------------------------------------------------------- history: approved run + completed trip last week (reports)
INSERT INTO planning_runs (id, carrier_company_id, delivery_date, status, trigger_kind, matrix_source, params, shipments_count, unassigned,
                           solo_cost, plan_cost, naive_km, plan_km, co2_kg, naive_co2_kg, created_at, computed_at, decided_at, solve_millis)
VALUES (1187, '00000000-0000-0000-0000-000000000001', CURRENT_DATE - 6, 'APPROVED', 'SCHEDULED', 'FALLBACK',
        '{"timeLimitS":60,"depot":"SZC1+WAW1+POZ1","vehicleTypes":["SEMI","TRUCK","VAN"],"includeBackhauls":true}', 3, '[]',
        4212.40, 2860.10, 1352.0, 905.0, 705.9, 1054.6,
        (CURRENT_DATE - 7 + time '15:00') AT TIME ZONE 'Europe/Warsaw', (CURRENT_DATE - 7 + time '15:01') AT TIME ZONE 'Europe/Warsaw',
        (CURRENT_DATE - 7 + time '16:10') AT TIME ZONE 'Europe/Warsaw', 4210)
ON CONFLICT (id) DO NOTHING;

INSERT INTO trips (id, number, carrier_company_id, run_id, trip_date, route_slot, status, vehicle_id, plate, vehicle_type_code, vehicle_description,
                   driver_id, driver_name, depot_code, planned_km, actual_km, planned_duration_min, actual_duration_min, planned_cost, actual_cost,
                   peak_weight_kg, peak_ldm, planned_seal, start_time, start_odometer, end_odometer, started_at, finished_at)
VALUES ('56000000-0000-0000-0000-000000000408', 'TR-0408', '00000000-0000-0000-0000-000000000001', 1187, CURRENT_DATE - 6, 1, 'COMPLETED',
        '52000000-0000-0000-0000-000000000001', 'ZS 4521K', 'SEMI_13_6', 'ciągnik + naczepa',
        '53000000-0000-0000-0000-000000000001', 'Damian Wilk', 'SZC1', 905.0, 912.0, 690, 705, 2860.10, 2880.40,
        14200, 7.6, 'PL4401998', '06:00', 411388, 412300,
        (CURRENT_DATE - 6 + time '06:02') AT TIME ZONE 'Europe/Warsaw', (CURRENT_DATE - 6 + time '17:47') AT TIME ZONE 'Europe/Warsaw')
ON CONFLICT (id) DO NOTHING;

INSERT INTO trip_stops (id, trip_id, seq, kind, company, place, address, window_from, window_to, eta, pallets, weight_kg, lat, lng, leg_km, leg_minutes,
                        shipment_ids, status, actual, pod, seal_number) VALUES
 ('57000000-0000-0000-0000-000000040801', '56000000-0000-0000-0000-000000000408', 1, 'PICKUP', 'Agro-Pol', 'SZC1', 'ul. Gdańska 14, 70-660 Szczecin', '06:00', '18:00', '06:10', 19, 14200, 53.4106, 14.5853, 1.2, 4, '[]', 'PICKED_UP', '06:12', NULL, 'PL4401998'),
 ('57000000-0000-0000-0000-000000040802', '56000000-0000-0000-0000-000000000408', 2, 'DELIVERY', 'Hurtownia Bałtyk', 'Łódź', 'ul. Piotrkowska 120, 90-006 Łódź', '10:00', '14:00', '11:40', 9, 6800, 51.7592, 19.4560, 520.0, 400, '[]', 'DELIVERED', '11:52', '{"podId":"58000000-0000-0000-0000-000000000001","signerName":"Anna Lis","photos":2,"signedAt":"2026-11-20T10:52:00Z"}', NULL),
 ('57000000-0000-0000-0000-000000040803', '56000000-0000-0000-0000-000000000408', 3, 'DELIVERY', 'Hurtownia Bałtyk', 'Warszawa', 'ul. Szyszkowa 35, 02-285 Warszawa', '13:00', '17:00', '14:20', 10, 7400, 52.1951, 20.9384, 135.0, 130, '[]', 'DELIVERED', '14:31', '{"podId":"58000000-0000-0000-0000-000000000002","signerName":"Jan Nowak","photos":1,"signedAt":"2026-11-20T13:31:00Z"}', NULL)
ON CONFLICT (id) DO NOTHING;

-- ---------------------------------------------------------------- today: approved trip TR-0412 of driver@nexlify.pl
INSERT INTO shipments (id, number, kind, order_id, order_number, seller_company_id, buyer_company_id, carrier_company_id, warehouse_id,
                       sender_name, receiver_name, pickup_address, pickup_lat, pickup_lng, dropoff_address, dropoff_city, dropoff_lat, dropoff_lng,
                       window_from, window_to, pool_date, weight_kg, volume_m3, floor_units, ldm, hu_count, max_hu_length_mm, max_hu_height_mm,
                       status, risk, solo_cost, allocated_cost, trip_id, planning_run_id, pickup_eta, delivery_eta) VALUES
 ('54000000-0000-0000-0000-000000000087', 'DST/2026/11/0087', 'ORDER', '55000000-0000-0000-0000-000000000087', 'ZAM/2026/11/0142', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Gdańska 14, 70-660 Szczecin', 53.4106, 14.5853, 'ul. Szyszkowa 35, 02-285 Warszawa', 'Warszawa', 52.1951, 20.9384,
  (CURRENT_DATE + time '13:00') AT TIME ZONE 'Europe/Warsaw', (CURRENT_DATE + time '17:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE, 1770, 4.03, 30, 1.2, 3, 1200, 1400, 'PLANNED', 'LOW', 1985.20, 1420.55, NULL, NULL, NULL, NULL),
 ('54000000-0000-0000-0000-000000000089', 'DST/2026/11/0089', 'ORDER', '55000000-0000-0000-0000-000000000089', 'ZAM/2026/11/0144', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000003',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Gołężycka 27, 60-357 Poznań', 52.4421, 16.9423, 'ul. Piotrkowska 120, 90-006 Łódź', 'Łódź', 51.7592, 19.4560,
  (CURRENT_DATE + time '10:00') AT TIME ZONE 'Europe/Warsaw', (CURRENT_DATE + time '14:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE, 1180, 2.69, 20, 0.8, 2, 1200, 1400, 'PLANNED', 'LOW', 1310.80, 938.15, NULL, NULL, NULL, NULL)
ON CONFLICT (id) DO NOTHING;

INSERT INTO shipment_handling_units (id, shipment_id, seq, sscc, kind, length_mm, width_mm, height_mm, weight_kg, stackable, locked)
SELECT md5('hu-' || s.id::text || '-' || g)::uuid, s.id, g,
       pg_temp.seed_sscc(s.number, g),
       'EUR', 1200, 800, 1400, round((s.weight_kg / s.hu_count)::numeric, 1), false, false
FROM shipments s, generate_series(1, s.hu_count) g
WHERE s.id IN ('54000000-0000-0000-0000-000000000087', '54000000-0000-0000-0000-000000000089')
ON CONFLICT (id) DO NOTHING;

INSERT INTO trips (id, number, carrier_company_id, run_id, trip_date, route_slot, status, vehicle_id, plate, vehicle_type_code, vehicle_description,
                   driver_id, driver_name, depot_code, planned_km, planned_duration_min, planned_cost, peak_weight_kg, peak_ldm, planned_seal, start_time)
VALUES ('56000000-0000-0000-0000-000000000412', 'TR-0412', '00000000-0000-0000-0000-000000000001', NULL, CURRENT_DATE, 1, 'APPROVED',
        '52000000-0000-0000-0000-000000000001', 'ZS 4521K', 'SEMI_13_6', 'ciągnik + naczepa',
        '53000000-0000-0000-0000-000000000001', 'Damian Wilk', 'SZC1', 618.0, 640, 2358.70, 2950, 2.0, 'PL4402117', '06:00')
ON CONFLICT (id) DO NOTHING;

INSERT INTO trip_stops (id, trip_id, seq, kind, company, place, address, warehouse_id, window_from, window_to, eta, pallets, weight_kg, lat, lng,
                        leg_km, leg_minutes, shipment_ids, contact_name, contact_phone) VALUES
 ('57000000-0000-0000-0000-000000041201', '56000000-0000-0000-0000-000000000412', 1, 'PICKUP', 'Agro-Pol', 'SZC1', 'ul. Gdańska 14, 70-660 Szczecin', '10000000-0000-0000-0000-000000000001', '06:00', '18:00', '06:10', 3, 1770, 53.4106, 14.5853, 1.2, 4, '["54000000-0000-0000-0000-000000000087"]', 'Krzysztof Polak', '+48 91 433 10 20'),
 ('57000000-0000-0000-0000-000000041202', '56000000-0000-0000-0000-000000000412', 2, 'PICKUP', 'Agro-Pol', 'POZ1', 'ul. Gołężycka 27, 60-357 Poznań', '10000000-0000-0000-0000-000000000003', '06:00', '18:00', '09:10', 2, 1180, 52.4421, 16.9423, 271.0, 165, '["54000000-0000-0000-0000-000000000089"]', 'Barbara Nowak', '+48 61 820 44 11'),
 ('57000000-0000-0000-0000-000000041203', '56000000-0000-0000-0000-000000000412', 3, 'DELIVERY', 'Hurtownia Bałtyk', 'Łódź', 'ul. Piotrkowska 120, 90-006 Łódź', NULL, '10:00', '14:00', '12:35', 2, 1180, 51.7592, 19.4560, 226.0, 180, '["54000000-0000-0000-0000-000000000089"]', 'Joanna Wiśniewska', '+48 600 100 012'),
 ('57000000-0000-0000-0000-000000041204', '56000000-0000-0000-0000-000000000412', 4, 'DELIVERY', 'Hurtownia Bałtyk', 'Warszawa', 'ul. Szyszkowa 35, 02-285 Warszawa', NULL, '13:00', '17:00', '15:05', 3, 1770, 52.1951, 20.9384, 135.0, 130, '["54000000-0000-0000-0000-000000000087"]', 'Joanna Wiśniewska', '+48 600 100 012')
ON CONFLICT (id) DO NOTHING;

UPDATE shipments SET trip_id = '56000000-0000-0000-0000-000000000412',
                     pickup_eta = CASE id WHEN '54000000-0000-0000-0000-000000000087' THEN (CURRENT_DATE + time '06:10') AT TIME ZONE 'Europe/Warsaw'
                                          ELSE (CURRENT_DATE + time '09:10') AT TIME ZONE 'Europe/Warsaw' END,
                     delivery_eta = CASE id WHEN '54000000-0000-0000-0000-000000000087' THEN (CURRENT_DATE + time '15:05') AT TIME ZONE 'Europe/Warsaw'
                                            ELSE (CURRENT_DATE + time '12:35') AT TIME ZONE 'Europe/Warsaw' END
WHERE id IN ('54000000-0000-0000-0000-000000000087', '54000000-0000-0000-0000-000000000089') AND trip_id IS NULL;

INSERT INTO dock_slots (id, carrier_company_id, slot_date, warehouse_id, warehouse_owner_id, warehouse_label, dock, start_at, end_at, trip_id, stop_id, ref, status) VALUES
 ('59000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001', CURRENT_DATE, '10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'SZC1 · Agro-Pol', 'Rampa 1',
  (CURRENT_DATE + time '06:10') AT TIME ZONE 'Europe/Warsaw', (CURRENT_DATE + time '06:55') AT TIME ZONE 'Europe/Warsaw', '56000000-0000-0000-0000-000000000412', '57000000-0000-0000-0000-000000041201', 'DST/0087', 'CONFIRMED'),
 ('59000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001', CURRENT_DATE, '10000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000020', 'POZ1 · Agro-Pol', 'Rampa 1',
  (CURRENT_DATE + time '09:10') AT TIME ZONE 'Europe/Warsaw', (CURRENT_DATE + time '09:45') AT TIME ZONE 'Europe/Warsaw', '56000000-0000-0000-0000-000000000412', '57000000-0000-0000-0000-000000041202', 'DST/0089', 'CONFIRMED')
ON CONFLICT (id) DO NOTHING;

INSERT INTO transport_documents (id, number, kind, trip_id, stop_seq, stop_name, status, created_at) VALUES
 ('5a000000-0000-0000-0000-000000000001', 'CMR/2026/11/0412', 'CMR', '56000000-0000-0000-0000-000000000412', NULL, NULL, 'ISSUED', (CURRENT_DATE - 1 + time '18:05') AT TIME ZONE 'Europe/Warsaw'),
 ('5a000000-0000-0000-0000-000000000002', 'PLZ/2026/11/0412', 'LOAD_PLAN', '56000000-0000-0000-0000-000000000412', 1, 'Agro-Pol', 'ISSUED', (CURRENT_DATE - 1 + time '18:05') AT TIME ZONE 'Europe/Warsaw'),
 ('5a000000-0000-0000-0000-000000000003', 'CMR/2026/11/0408', 'CMR', '56000000-0000-0000-0000-000000000408', NULL, NULL, 'SIGNED', (CURRENT_DATE - 7 + time '16:15') AT TIME ZONE 'Europe/Warsaw')
ON CONFLICT (id) DO NOTHING;

-- Warehouses used by the orders/inventory seed (inventory V905: STG1 Agro-Pol, GDY1 Mega-Trade) as pickup points, and
-- the shipment of the PAID order ZAM/2026/11/0011 (orders seed …00a0-000000000011, inventory V907) waiting for the
-- warehouse: inventory ShipmentReady → READY_FOR_PLANNING, its packed SSCCs replace the planned ones.
INSERT INTO pickup_points (warehouse_id, owner_company_id, code, company_name, address, lat, lng, window_from, window_to, dock_count, auto_ready) VALUES
 ('00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0000-000000000020', 'STG1', 'Agro-Pol', 'ul. Pyrzycka 50, 73-110 Stargard', 53.3366, 15.0500, '06:00', '18:00', 3, false),
 ('00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0000-000000000030', 'GDY1', 'Mega-Trade', 'ul. Kwiatkowskiego 8, 81-127 Gdynia', 54.5420, 18.4800, '07:00', '18:00', 2, false)
ON CONFLICT DO NOTHING;

INSERT INTO shipments (id, number, kind, order_id, order_number, seller_company_id, buyer_company_id, carrier_company_id, warehouse_id,
                       sender_name, receiver_name, pickup_address, pickup_lat, pickup_lng, dropoff_address, dropoff_city, dropoff_lat, dropoff_lng,
                       window_from, window_to, pool_date, weight_kg, volume_m3, floor_units, ldm, hu_count, max_hu_length_mm, max_hu_height_mm,
                       status, risk, solo_cost) VALUES
 ('54000000-0000-0000-0000-000000000111', 'DST/2026/11/0111', 'ORDER', '00000000-0000-0000-00a0-000000000011', 'ZAM/2026/11/0011', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0002-000000000020',
  'Agro-Pol', 'Hurtownia Bałtyk', 'ul. Pyrzycka 50, 73-110 Stargard', 53.3366, 15.0500, 'ul. Elbląska 61, 80-718 Gdańsk', 'Gdańsk', 54.3721, 18.6738,
  ((CURRENT_DATE + 1) + time '08:00') AT TIME ZONE 'Europe/Warsaw', ((CURRENT_DATE + 1) + time '14:00') AT TIME ZONE 'Europe/Warsaw', CURRENT_DATE + 1, 520, 1.15, 10, 0.4, 1, 1200, 1300, 'AWAITING_READINESS', 'LOW', NULL)
ON CONFLICT (id) DO NOTHING;
INSERT INTO shipment_handling_units (id, shipment_id, seq, sscc, kind, length_mm, width_mm, height_mm, weight_kg, stackable, locked) VALUES
 (md5('hu-54000000-0000-0000-0000-000000000111-1')::uuid, '54000000-0000-0000-0000-000000000111', 1, pg_temp.seed_sscc('DST/2026/11/0111', 1), 'EUR', 1200, 800, 1300, 520, false, false)
ON CONFLICT DO NOTHING;

-- =====================================================================================================================
-- F-41: canonical demo identity (users seed = source of truth, backend/README.md "Canonical demo identity"), re-applied
-- to databases seeded before the change. Hurtownia Bałtyk drop-offs (Gdańsk, Warszawa, Łódź, Stargard, …) are the
-- users company_locations of …0010; pickup points = inventory warehouses. Keyed by id, idempotent.
-- =====================================================================================================================
UPDATE drivers SET name = 'Damian Wilk', phone = '+48 600 100 008', email = 'driver@nexlify.pl'
WHERE id = '53000000-0000-0000-0000-000000000001';
UPDATE trips SET driver_name = 'Damian Wilk' WHERE driver_id = '53000000-0000-0000-0000-000000000001';
UPDATE pickup_points SET address = 'ul. Kwiatkowskiego 8, 81-127 Gdynia' WHERE warehouse_id = '00000000-0000-0000-0002-000000000030';
UPDATE shipments SET dropoff_address = 'ul. Elbląska 61, 80-718 Gdańsk', dropoff_city = 'Gdańsk', dropoff_lat = 54.3721,
                     dropoff_lng = 18.6738
WHERE id = '54000000-0000-0000-0000-000000000111';
UPDATE trip_stops SET contact_name = 'Krzysztof Polak' WHERE id = '57000000-0000-0000-0000-000000041201';
UPDATE trip_stops SET contact_name = 'Barbara Nowak' WHERE id = '57000000-0000-0000-0000-000000041202';
UPDATE trip_stops SET contact_name = 'Joanna Wiśniewska', contact_phone = '+48 600 100 012'
WHERE id IN ('57000000-0000-0000-0000-000000041203', '57000000-0000-0000-0000-000000041204');
-- shipment lines copied from orders carry the line GTIN as "sku": GS1 check digit corrected
UPDATE shipments SET lines = regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(regexp_replace(lines, '(?<![0-9])5900000120086(?![0-9])', '5900000120089', 'g'), '(?<![0-9])5901234000011(?![0-9])', '5901234000017', 'g'), '(?<![0-9])5901234000028(?![0-9])', '5901234000024', 'g'), '(?<![0-9])5901234000035(?![0-9])', '5901234000031', 'g'), '(?<![0-9])5901234000042(?![0-9])', '5901234000048', 'g'), '(?<![0-9])5901234567012(?![0-9])', '5901234567015', 'g'), '(?<![0-9])5901234999012(?![0-9])', '5901234999014', 'g'), '(?<![0-9])5905513002217(?![0-9])', '5905513002211', 'g'), '(?<![0-9])5906660102231(?![0-9])', '5906660102236', 'g'), '(?<![0-9])5906660102248(?![0-9])', '5906660102243', 'g'), '(?<![0-9])5907712000530(?![0-9])', '5907712000531', 'g')
WHERE lines ~ '(?<![0-9])(5900000120086|5901234000011|5901234000028|5901234000035|5901234000042|5901234567012|5901234999012|5905513002217|5906660102231|5906660102248|5907712000530)(?![0-9])';
-- RFQ-award shipments of E2E runs got the buyer's stale head-office address from the orders directory.
UPDATE shipments SET dropoff_address = 'ul. Długie Pobrzeże 12, 80-888 Gdańsk', dropoff_city = 'Gdańsk'
WHERE buyer_company_id = '00000000-0000-0000-0000-000000000010' AND dropoff_address = 'ul. Hutnicza 12, Gdynia';

-- SSCC check digits: earlier seeds appended a constant '0' instead of the GS1 mod-10 check digit and their serials
-- (number * 10 + seq) overlapped the runtime generator. Re-key every seeded HU by id (idempotent); units adopted
-- from inventory's ShipmentReady labels have random ids and stay untouched.
UPDATE shipment_handling_units hu SET sscc = pg_temp.seed_sscc(s.number, g)
FROM shipments s, generate_series(1, s.hu_count) g
WHERE s.id::text LIKE '54000000-%'
  AND hu.id = md5('hu-' || s.id::text || '-' || g)::uuid
  AND hu.sscc <> pg_temp.seed_sscc(s.number, g);

-- Runtime numbers (NumberSequences: DST/<yyyy>/<mm> from 101, CMR|PLZ|…/<yyyy>/<mm> from 301) must never reuse a
-- seeded human number: the seeded DST/2026/11/0111 collided with the 11th live shipment (duplicate key on
-- shipments.number, logistics-commands → DLT). Lift every sequence above the highest seeded number. Idempotent.
INSERT INTO number_sequences (seq_key, value)
SELECT regexp_replace(number, '/[0-9]+$', ''), max(substring(number FROM '[0-9]+$')::bigint)
FROM (SELECT number FROM shipments WHERE id::text LIKE '54000000-%'
      UNION ALL
      SELECT number FROM transport_documents WHERE id::text LIKE '5a000000-%') seeded
GROUP BY 1
ON CONFLICT (seq_key) DO UPDATE SET value = GREATEST(number_sequences.value, EXCLUDED.value);
