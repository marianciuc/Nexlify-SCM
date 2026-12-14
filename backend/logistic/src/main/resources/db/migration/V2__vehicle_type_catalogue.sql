-- Vehicle type catalogue (vault 21 §4.4, WP-10 step 1). Body sizes/payload are market values, cost rates and CO2
-- factors are model assumptions (calibrated in chapter 5); values aligned with the planner UI (ops-fixtures).
INSERT INTO vehicle_types (code, label, plan_class, payload_kg, pallets, ldm, length_mm, width_mm, height_mm, volume_m3,
                           profile, fixed_cost, rate_per_km, rate_per_hour, co2_per_km, seal_required, optional, sort_order)
VALUES ('VAN_3_5T', 'VAN 3,5 t', 'VAN', 1100, 8, 4.2, 4850, 2100, 2300, 23.4, 'car', 120.00, 2.10, 55.00, 0.24, false, false, 1),
       ('TRUCK_12T', 'TRUCK 12 t', 'TRUCK', 6000, 15, 7.2, 7200, 2450, 2500, 44.1, 'truck', 250.00, 3.10, 70.00, 0.52, true, false, 2),
       ('SEMI_13_6', 'SEMI 13,6 m', 'SEMI', 24000, 33, 13.6, 13600, 2480, 2700, 91.1, 'truck', 400.00, 4.20, 85.00, 0.78, true, false, 3),
       ('CONTAINER_40HC', 'CONTAINER 40HC', 'SEMI', 26500, 24, 12.0, 12030, 2350, 2690, 76.0, 'truck', 450.00, 4.60, 90.00, 0.82, true, true, 4)
ON CONFLICT (code) DO NOTHING;
