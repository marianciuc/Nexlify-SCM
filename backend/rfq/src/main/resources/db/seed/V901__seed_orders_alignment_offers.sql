-- Dev-only (profile local): catalog/offer projection rows for the inventory V905 demo offers used by the orders seed
-- (NPK, pasza — Agro-Pol STG1; folia, paleta EUR — Mega-Trade GDY1). Inventory seeds them with SQL, so no
-- OfferUpserted/MasterProductUpserted ever reaches rfq; without these rows a bid on them answers 422 BID_OFFER_INVALID.
INSERT INTO catalog_products (id, name, gtin, category, unit, status, updated_at) VALUES
 ('20000000-0000-0000-0000-000000000201', 'Nawóz NPK 15-15-15 25 kg', '5901234000011', 'Rolnictwo › Nawozy', 'worek', 'ACTIVE', now()),
 ('20000000-0000-0000-0000-000000000202', 'Pasza dla bydła 30 kg', '5901234000028', 'Rolnictwo › Pasze', 'worek', 'ACTIVE', now()),
 ('20000000-0000-0000-0000-000000000203', 'Folia stretch 23 µm 1,5 kg', '5901234000035', 'Opakowania › Folie', 'rolka', 'ACTIVE', now()),
 ('20000000-0000-0000-0000-000000000204', 'Paleta EUR 1200×800', '5901234000042', 'Opakowania › Palety', 'szt.', 'ACTIVE', now())
ON CONFLICT (id) DO NOTHING;

INSERT INTO seller_offers (id, seller_company_id, master_product_id, sku, status, net_price, unit_cost, lead_time_days, updated_at) VALUES
 ('00000000-0000-0000-0001-000000000001', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000201', 'NPK-15-25', 'ACTIVE', 89.00, 62.0000, 2, now()),
 ('00000000-0000-0000-0001-000000000002', '00000000-0000-0000-0000-000000000020', '20000000-0000-0000-0000-000000000202', 'PASZA-B-30', 'ACTIVE', 64.50, 47.1000, 2, now()),
 ('00000000-0000-0000-0001-000000000003', '00000000-0000-0000-0000-000000000030', '20000000-0000-0000-0000-000000000203', 'MT-FS23-15', 'ACTIVE', 42.00, 31.4000, 2, now()),
 ('00000000-0000-0000-0001-000000000004', '00000000-0000-0000-0000-000000000030', '20000000-0000-0000-0000-000000000204', 'MT-PAL-EUR', 'ACTIVE', 55.00, 41.0000, 2, now())
ON CONFLICT (id) DO NOTHING;
