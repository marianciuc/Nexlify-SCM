-- Dev-only (profile local): offers and warehouses with the exact ids used by the orders lane seed
-- (backend/orders/src/main/resources/db/seed/R__local_seed_orders.sql): offers 00000000-0000-0000-0001-00000000000{1..4},
-- warehouses 00000000-0000-0000-0002-000000000020 (Agro-Pol) and …0002-000000000030 (Mega-Trade).

INSERT INTO categories (id, parent_id, name, sort_order) VALUES
 ('agro', NULL, 'Rolnictwo', 4),
 ('agro-fertilizers', 'agro', 'Nawozy', 1),
 ('agro-feed', 'agro', 'Pasze', 2)
ON CONFLICT (id) DO NOTHING;

INSERT INTO warehouses (id, owner_company_id, code, name, address, lat, lng, docks, hours, zones, capacity_units) VALUES
 ('00000000-0000-0000-0002-000000000020', '00000000-0000-0000-0000-000000000020', 'STG1', 'Magazyn Stargard',
  'ul. Pyrzycka 50, Stargard', 53.3366, 15.0500, 3, 'pn–pt 06:00–20:00', 'Regały, Strefa nawozów, Strefa przyjęć', 20000),
 ('00000000-0000-0000-0002-000000000030', '00000000-0000-0000-0000-000000000030', 'GDY1', 'Magazyn Gdynia',
  'ul. Hutnicza 40, Gdynia', 54.5420, 18.4800, 2, 'pn–pt 07:00–19:00', 'Regały, Plac', 12000);

INSERT INTO master_products (id, name, name_normalized, gtin, brand, category_id, status, params, attributes, photos, pallet, weight_kg, verified, created_by_company, created_at, updated_at) VALUES
 ('20000000-0000-0000-0000-000000000201', 'Nawóz NPK 15-15-15 25 kg', 'nawoz npk 15 15 15 25 kg', '5901234000011', 'Agro-Pol', 'agro-fertilizers', 'ACTIVE',
  '[{"label":"Skład","value":"N 15 · P 15 · K 15"},{"label":"Opakowanie","value":"worek 25 kg · 40 worków / paleta"}]', '{"weight":"25 kg"}', 2, '40 worków · 1000 kg', 25, TRUE,
  '00000000-0000-0000-0000-000000000020', now() - interval '150 days', now() - interval '3 days'),
 ('20000000-0000-0000-0000-000000000202', 'Pasza dla bydła 30 kg', 'pasza dla bydla 30 kg', '5901234000028', 'Agro-Pol', 'agro-feed', 'ACTIVE',
  '[{"label":"Opakowanie","value":"worek 30 kg · 35 worków / paleta"}]', '{"weight":"30 kg"}', 1, '35 worków · 1050 kg', 30, TRUE,
  '00000000-0000-0000-0000-000000000020', now() - interval '150 days', now() - interval '3 days'),
 ('20000000-0000-0000-0000-000000000203', 'Folia stretch 23 µm 1,5 kg', 'folia stretch 23 µm 1 5 kg', '5901234000035', 'Folmax', 'packaging-foils', 'ACTIVE',
  '[{"label":"Grubość","value":"23 µm"},{"label":"Waga rolki","value":"1,5 kg"}]', '{"thickness":"23 µm"}', 1, '300 rolek · 460 kg', 1.5, TRUE,
  '00000000-0000-0000-0000-000000000030', now() - interval '150 days', now() - interval '3 days'),
 ('20000000-0000-0000-0000-000000000204', 'Paleta EUR 1200×800', 'paleta eur 1200 800', '5901234000042', 'EPAL', 'packaging-pallets', 'ACTIVE',
  '[{"label":"Wymiary","value":"1200×800×144 mm"},{"label":"Nośność","value":"1500 kg"}]', '{}', 1, '15 szt. · 375 kg', 25, TRUE,
  '00000000-0000-0000-0000-000000000030', now() - interval '150 days', now() - interval '3 days');

INSERT INTO master_product_history (id, product_id, kind, subject, at, actor)
SELECT md5('mph-created-' || id::text)::uuid, id, 'CREATED', NULL, created_at, 'SYSTEM'
FROM master_products WHERE id IN ('20000000-0000-0000-0000-000000000201', '20000000-0000-0000-0000-000000000202',
                                  '20000000-0000-0000-0000-000000000203', '20000000-0000-0000-0000-000000000204');

INSERT INTO offers (id, master_product_id, seller_company_id, sku, status, unit, net_price, unit_cost, price_source, price_mode, tiers, moq, multiple, batch_policy, lead_time_days, weight_kg, units_per_carton, cartons_per_pallet, gross_weight_kg, created_at, updated_at) VALUES
 ('00000000-0000-0000-0001-000000000001', '20000000-0000-0000-0000-000000000201', '00000000-0000-0000-0000-000000000020', 'NPK-15-25', 'ACTIVE', 'worek', 89.00, 62.0000, 'PRICE_LIST', 'manual', '[{"minQty":1,"unitPrice":89.00}]', 10, 10, 'FIFO', 2, 25, 1, 40, 25, now() - interval '120 days', now() - interval '2 days'),
 ('00000000-0000-0000-0001-000000000002', '20000000-0000-0000-0000-000000000202', '00000000-0000-0000-0000-000000000020', 'PASZA-B-30', 'ACTIVE', 'worek', 64.50, 47.1000, 'PRICE_LIST', 'manual', '[{"minQty":1,"unitPrice":64.50}]', 10, 10, 'FEFO', 2, 30, 1, 35, 30, now() - interval '120 days', now() - interval '2 days'),
 ('00000000-0000-0000-0001-000000000003', '20000000-0000-0000-0000-000000000203', '00000000-0000-0000-0000-000000000030', 'MT-FS23-15', 'ACTIVE', 'rolka', 42.00, 31.4000, 'PRICE_LIST', 'manual', '[{"minQty":1,"unitPrice":42.00}]', 12, 12, 'FIFO', 3, 1.5, 6, 50, 9, now() - interval '120 days', now() - interval '2 days'),
 ('00000000-0000-0000-0001-000000000004', '20000000-0000-0000-0000-000000000204', '00000000-0000-0000-0000-000000000030', 'MT-PAL-EUR', 'ACTIVE', 'szt.', 55.00, 41.0000, 'PRICE_LIST', 'manual', '[{"minQty":1,"unitPrice":55.00}]', 10, 10, 'FIFO', 3, 25, 1, 15, 25, now() - interval '120 days', now() - interval '2 days');

INSERT INTO offer_price_history (id, offer_id, at, net_price, source, by_user, event)
SELECT md5('oph-' || id::text)::uuid, id, created_at, net_price, price_source, 'SYSTEM', 'created'
FROM offers WHERE id::text LIKE '00000000-0000-0000-0001-%';

INSERT INTO batches (id, seller_company_id, offer_id, warehouse_id, batch_no, receipt_no, received_at, supplier_name, expires_at, location, received, on_hand, unit_cost) VALUES
 ('40000000-0000-0000-0000-000000000951', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0001-000000000001', '00000000-0000-0000-0002-000000000020', 'P/2026/10/011', 'PZ/2026/10/0201', now() - interval '45 days', 'Grupa Azoty S.A.', '2028-10-01', 'N-01-01', 1200, 1100, 62.0000),
 ('40000000-0000-0000-0000-000000000952', '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0001-000000000002', '00000000-0000-0000-0002-000000000020', 'P/2026/10/012', 'PZ/2026/10/0202', now() - interval '40 days', 'De Heus sp. z o.o.', '2027-04-30', 'P-02-01', 600, 510, 47.1000),
 ('40000000-0000-0000-0000-000000000953', '00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0001-000000000003', '00000000-0000-0000-0002-000000000030', 'P/2026/10/021', 'PZ/2026/10/0203', now() - interval '35 days', 'Folmax sp. z o.o.', NULL, 'G-01-03', 900, 776, 31.4000),
 ('40000000-0000-0000-0000-000000000954', '00000000-0000-0000-0000-000000000030', '00000000-0000-0000-0001-000000000004', '00000000-0000-0000-0002-000000000030', 'P/2026/10/042', 'PZ/2026/10/0204', now() - interval '50 days', 'Tartak Las', NULL, 'PLAC-1', 300, 240, 41.0000);

INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, target, target_short, quantity, balance_after, unit_cost)
SELECT md5('bm-pz-' || id::text)::uuid, id, received_at, receipt_no, 'PZ', supplier_name, split_part(supplier_name, ' ', 1), received, received, unit_cost
FROM batches WHERE id::text LIKE '40000000-0000-0000-0000-00000000095%';
INSERT INTO batch_movements (id, batch_id, at, document_no, document_type, target, target_short, order_no, buyer_company_id, buyer_name, delivered, quantity, balance_after, unit_cost)
SELECT md5('bm-wz-' || id::text)::uuid, id, received_at + interval '10 days', 'WZ/2026/11/0' || right(id::text, 3), 'WZ',
       'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk', NULL, '00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.', TRUE,
       -(received - on_hand), on_hand, unit_cost
FROM batches WHERE id::text LIKE '40000000-0000-0000-0000-00000000095%' AND on_hand < received;

INSERT INTO stock_levels (id, offer_id, warehouse_id, reorder_point, notify) VALUES
 ('50000000-0000-0000-0000-000000000951', '00000000-0000-0000-0001-000000000001', '00000000-0000-0000-0002-000000000020', 300, '["WSV","SAL"]'),
 ('50000000-0000-0000-0000-000000000952', '00000000-0000-0000-0001-000000000002', '00000000-0000-0000-0002-000000000020', 200, '["WSV"]'),
 ('50000000-0000-0000-0000-000000000953', '00000000-0000-0000-0001-000000000003', '00000000-0000-0000-0002-000000000030', 120, '["WSV"]'),
 ('50000000-0000-0000-0000-000000000954', '00000000-0000-0000-0001-000000000004', '00000000-0000-0000-0002-000000000030', 60, '["WSV","OWN"]')
ON CONFLICT (offer_id, warehouse_id) DO NOTHING;
