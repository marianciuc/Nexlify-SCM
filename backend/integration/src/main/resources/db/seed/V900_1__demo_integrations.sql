-- Dev-only demo data (profile `local`), consistent with frontend/src/api/company/fixtures.ts and the shared demo
-- tenants of the backend implementation brief. API key hashes are random placeholders (no usable keys); webhook
-- secrets are encrypted at startup by DemoWebhookSecrets (they must be AES-GCM with the runtime KEK).
--   Agro-Pol (seller)          00000000-0000-0000-0000-000000000020
--   Mega-Trade (buyer+seller)  00000000-0000-0000-0000-000000000030
--   Hurtownia Bałtyk (buyer)   00000000-0000-0000-0000-000000000010

INSERT INTO connections (id, company_id, name, type, scopes, capabilities, key_hash, key_mask, status,
                         rate_limit_per_minute, created_at, created_by, last_used_at, revoked_at)
VALUES ('c0000000-0000-0000-0000-000000000201', '00000000-0000-0000-0000-000000000020', 'ERP Comarch Optima',
        'CSV_API', 'OFFERS,RECEIPTS,ORDERS', 'SELL', md5('seed-optima') || md5('seed-optima-2'), 'nx_live_…7f3a',
        'ACTIVE', 600, now() - interval '24 days', 'Anna Kowalska', now() - interval '4 days', NULL),
       ('c0000000-0000-0000-0000-000000000202', '00000000-0000-0000-0000-000000000020', 'WMS Magazyn Warszawa',
        'JSON_API', 'RECEIPTS', 'SELL', md5('seed-wms') || md5('seed-wms-2'), 'nx_live_…c21d',
        'ACTIVE', 600, now() - interval '45 days', 'Anna Kowalska', now() - interval '5 days', NULL),
       ('c0000000-0000-0000-0000-000000000203', '00000000-0000-0000-0000-000000000020', 'Arkusz cennika (test)',
        'CSV', 'OFFERS', 'SELL', md5('seed-cennik') || md5('seed-cennik-2'), 'nx_test_…09be',
        'REVOKED', 60, now() - interval '29 days', 'Jan Nowak', now() - interval '24 days', now() - interval '24 days'),
       ('c0000000-0000-0000-0000-000000000301', '00000000-0000-0000-0000-000000000030', 'enova365',
        'CSV_API', 'OFFERS,ORDERS', 'BUY,SELL', md5('seed-enova') || md5('seed-enova-2'), 'nx_live_…a81e',
        'ACTIVE', 600, now() - interval '20 days', 'Marek Zieliński', now() - interval '2 days', NULL),
       ('c0000000-0000-0000-0000-000000000101', '00000000-0000-0000-0000-000000000010', 'ERP Symfonia',
        'JSON_API', 'ORDERS', 'BUY', md5('seed-symfonia') || md5('seed-symfonia-2'), 'nx_live_…44b0',
        'ACTIVE', 600, now() - interval '30 days', 'Piotr Wiśniewski', now() - interval '1 day', NULL);

INSERT INTO mapping_profiles (id, connection_id, entity, version, file_name, separator, encoding, sample_rows,
                              columns_json, saved_at)
VALUES ('d0000000-0000-0000-0000-000000000201', 'c0000000-0000-0000-0000-000000000201', 'OFFERS', 1,
        'oferty_listopad.csv', ';', 'UTF-8', 1248,
        '[{"column":"sku","field":"externalSku","rule":"single","example":"ON-4471"},'
        || '{"column":"nazwa","field":"offerName","rule":null,"example":"Folia stretch 23 µm 500 mm"},'
        || '{"column":"ean","field":"gtin","rule":"catalogCheck","example":"5901234123457"},'
        || '{"column":"cena_netto","field":"netPrice","rule":"decimalComma","example":"17,20"},'
        || '{"column":"moq","field":"moq","rule":"integer","example":"40"},'
        || '{"column":"magazyn","field":"warehouse","rule":"warehouseCode","example":"WAW1"}]',
        now() - interval '24 days');

INSERT INTO import_jobs (id, company_id, connection_id, kind, file_name, size_bytes, dry_run, idempotency_key,
                         mapping_version, status, total_rows, created_count, updated_count, skipped_count,
                         error_count, progress, created_at, started_at, finished_at)
VALUES (2211, '00000000-0000-0000-0000-000000000020', 'c0000000-0000-0000-0000-000000000201', 'OFFERS',
        'oferty_listopad.csv', 411840, false, 'imp-2026-11-22-oferty-01', 1, 'COMPLETED_WITH_ERRORS', 1248, 3, 1231,
        0, 14, 100, now() - interval '4 days', now() - interval '4 days', now() - interval '4 days' + interval '41 seconds'),
       (2210, '00000000-0000-0000-0000-000000000020', 'c0000000-0000-0000-0000-000000000202', 'RECEIPTS',
        'przyjecia_2111.json', 11880, false, 'imp-2026-11-21-przyjecia-01', NULL, 'COMPLETED', 36, 36, 0, 0, 0, 100,
        now() - interval '5 days', now() - interval '5 days', now() - interval '5 days' + interval '6 seconds'),
       (2203, '00000000-0000-0000-0000-000000000020', 'c0000000-0000-0000-0000-000000000201', 'RECEIPTS',
        'przyjecia_W44.csv', 19140, false, 'imp-2026-10-31-przyjecia-01', NULL, 'COMPLETED', 58, 58, 0, 0, 0, 100,
        now() - interval '26 days', now() - interval '26 days', now() - interval '26 days' + interval '8 seconds'),
       (2198, '00000000-0000-0000-0000-000000000020', 'c0000000-0000-0000-0000-000000000201', 'OFFERS',
        'oferty_pazdziernik.csv', 394680, false, 'imp-2026-10-24-oferty-01', 1, 'COMPLETED', 1196, 12, 1184, 0, 0,
        100, now() - interval '33 days', now() - interval '33 days', now() - interval '33 days' + interval '39 seconds'),
       (2205, '00000000-0000-0000-0000-000000000030', 'c0000000-0000-0000-0000-000000000301', 'OFFERS',
        'cennik_enova.csv', 52800, false, 'imp-2026-11-10-enova-01', NULL, 'COMPLETED', 160, 160, 0, 0, 0, 100,
        now() - interval '16 days', now() - interval '16 days', now() - interval '16 days' + interval '9 seconds');

-- The 14 rejected rows of import #2211 (the four drawn in Figma + ten of the same kinds).
INSERT INTO import_job_rows (job_id, row_no, sku, raw_json, status, error_code, error_column, error_message,
                             error_detail, attempts)
VALUES (2211, 17, 'ON-4502',
        '[{"column":"sku","value":"ON-4502"},{"column":"nazwa","value":"Folia stretch 23 µm 500 mm"},{"column":"ean","value":"5901234999990"},{"column":"cena_netto","value":"17,20"}]',
        'FAILED_DOMAIN', 'GTIN_NOT_FOUND', 'ean', 'GTIN 5901234999990 nie istnieje w katalogu',
        'GTIN 5901234999990 nie istnieje w katalogu produktów Nexlify.', 1),
       (2211, 44, 'ON-4519',
        '[{"column":"sku","value":"ON-4519"},{"column":"nazwa","value":"Taśma pakowa 48 mm × 66 m"},{"column":"cena_netto","value":"17.2O"},{"column":"moq","value":"36"}]',
        'FAILED_VALIDATION', 'PRICE_FORMAT', 'cena_netto', '„17.2O” — litera O zamiast zera',
        'Wartość „17.2O” nie jest liczbą — zawiera literę O zamiast zera.', 0),
       (2211, 102, 'ON-4611',
        '[{"column":"sku","value":"ON-4611"},{"column":"nazwa","value":"Karton klapowy 400×300×200"},{"column":"cena_netto","value":"2,35"},{"column":"moq","value":"45"}]',
        'FAILED_DOMAIN', 'MOQ_STEP', 'moq', 'MOQ 45 nie jest wielokrotnością kroku 40',
        'Minimalna ilość 45 nie jest wielokrotnością kroku zamówienia 40.', 1),
       (2211, 388, 'ON-4980',
        '[{"column":"sku","value":"ON-4980"},{"column":"nazwa","value":"Wypełniacz papierowy 80 g"},{"column":"cena_netto","value":"54,00"},{"column":"moq","value":"10"}]',
        'FAILED_VALIDATION', 'DUPLICATE_SKU', 'sku', 'SKU powtórzone w wierszu 12',
        'SKU ON-4980 występuje już w wierszu 12 tego pliku.', 0);

INSERT INTO import_job_rows (job_id, row_no, sku, raw_json, status, error_code, error_column, error_message,
                             error_detail, attempts)
SELECT 2211, 420 + i * 67, 'ON-' || (5010 + i * 13),
       '[{"column":"sku","value":"ON-' || (5010 + i * 13) || '"},{"column":"nazwa","value":"Pozycja importu"},{"column":"ean","value":"5901234999990"},{"column":"cena_netto","value":"17,20"}]',
       CASE i % 4 WHEN 0 THEN 'FAILED_DOMAIN' WHEN 1 THEN 'FAILED_VALIDATION' WHEN 2 THEN 'FAILED_DOMAIN' ELSE 'FAILED_VALIDATION' END,
       CASE i % 4 WHEN 0 THEN 'GTIN_NOT_FOUND' WHEN 1 THEN 'PRICE_FORMAT' WHEN 2 THEN 'MOQ_STEP' ELSE 'DUPLICATE_SKU' END,
       CASE i % 4 WHEN 0 THEN 'ean' WHEN 1 THEN 'cena_netto' WHEN 2 THEN 'moq' ELSE 'sku' END,
       CASE i % 4 WHEN 0 THEN 'GTIN 5901234999990 nie istnieje w katalogu' WHEN 1 THEN '„17.2O” — litera O zamiast zera'
                  WHEN 2 THEN 'MOQ 45 nie jest wielokrotnością kroku 40' ELSE 'SKU powtórzone w wierszu ' || (420 + i * 67 - 31) END,
       CASE i % 4 WHEN 0 THEN 'GTIN 5901234999990 nie istnieje w katalogu produktów Nexlify.'
                  WHEN 1 THEN 'Wartość „17.2O” nie jest liczbą — zawiera literę O zamiast zera.'
                  WHEN 2 THEN 'Minimalna ilość 45 nie jest wielokrotnością kroku zamówienia 40.'
                  ELSE 'SKU ON-' || (5010 + i * 13) || ' występuje już w wierszu ' || (420 + i * 67 - 31) || ' tego pliku.' END,
       0
FROM generate_series(0, 9) AS i;

-- Webhooks: secret_enc 'SEED' is replaced with a real encrypted secret on the first local start.
INSERT INTO webhooks (id, company_id, name, url, events, status, secret_enc, secret_mask, consecutive_failures,
                      last_delivery_at, last_code, created_at, updated_at)
VALUES ('e0000000-0000-0000-0000-000000000201', '00000000-0000-0000-0000-000000000020', 'ERP Comarch Optima',
        'https://erp.agro-pol.example/hooks/nexlify', 'order.status_changed,invoice.issued', 'ACTIVE', 'SEED',
        'whsec_••••••••••••••••••••3f9a', 0, now() - interval '4 days', 200, now() - interval '24 days', now() - interval '4 days'),
       ('e0000000-0000-0000-0000-000000000202', '00000000-0000-0000-0000-000000000020', 'WMS Magazyn Warszawa',
        'https://wms.agro-pol.example/in', 'shipment.delivered', 'ACTIVE', 'SEED',
        'whsec_••••••••••••••••••••81c2', 0, now() - interval '6 days', 200, now() - interval '45 days', now() - interval '6 days'),
       ('e0000000-0000-0000-0000-000000000203', '00000000-0000-0000-0000-000000000020', 'Zapier',
        'https://hooks.zapier.example/hooks/catch/8812/nexlify', 'rfq.awarded', 'RETRYING', 'SEED',
        'whsec_••••••••••••••••••••a07e', 3, now() - interval '1 hour', 503, now() - interval '20 days', now() - interval '1 hour'),
       ('e0000000-0000-0000-0000-000000000101', '00000000-0000-0000-0000-000000000010', 'ERP Symfonia',
        'https://erp.hurtownia-baltyk.example/nexlify/webhooks', 'order.status_changed,shipment.delivered,rfq.awarded', 'ACTIVE',
        'SEED', 'whsec_••••••••••••••••••••5d10', 0, now() - interval '1 day', 200, now() - interval '30 days', now() - interval '1 day');

-- Seeded history rows are not re-sent: DELIVERED / DEAD, and the RETRYING one is scheduled far ahead.
INSERT INTO webhook_deliveries (id, webhook_id, company_id, event_id, event, url, payload, status, attempt,
                                max_attempts, code, duration_ms, last_error, next_attempt_at, created_at)
VALUES ('f0000000-0000-0000-0000-000000000001', 'e0000000-0000-0000-0000-000000000201',
        '00000000-0000-0000-0000-000000000020', 'a0000000-0000-0000-0000-000000000001', 'order.status_changed',
        'https://erp.agro-pol.example/hooks/nexlify',
        '{"schema":"nexlify.webhook.v1","id":"a0000000-0000-0000-0000-000000000001","type":"order.status_changed","data":{"orderNumber":"ZAM/2026/11/0042","from":"PAID","to":"IN_PROCESSING"}}',
        'DELIVERED', 1, 8, 200, 142, NULL, NULL, now() - interval '4 days'),
       ('f0000000-0000-0000-0000-000000000002', 'e0000000-0000-0000-0000-000000000203',
        '00000000-0000-0000-0000-000000000020', 'a0000000-0000-0000-0000-000000000002', 'rfq.awarded',
        'https://hooks.zapier.example/hooks/catch/8812/nexlify',
        '{"schema":"nexlify.webhook.v1","id":"a0000000-0000-0000-0000-000000000002","type":"rfq.awarded","data":{"rfqNumber":"RFQ/2026/11/0007"}}',
        'RETRYING', 3, 8, 503, NULL, 'HTTP 503', now() + interval '30 days', now() - interval '1 hour'),
       ('f0000000-0000-0000-0000-000000000003', 'e0000000-0000-0000-0000-000000000203',
        '00000000-0000-0000-0000-000000000020', 'a0000000-0000-0000-0000-000000000003', 'rfq.awarded',
        'https://hooks.zapier.example/hooks/catch/8812/nexlify',
        '{"schema":"nexlify.webhook.v1","id":"a0000000-0000-0000-0000-000000000003","type":"rfq.awarded","data":{"rfqNumber":"RFQ/2026/11/0003"}}',
        'DEAD', 8, 8, 503, NULL, 'HTTP 503', NULL, now() - interval '9 days'),
       ('f0000000-0000-0000-0000-000000000004', 'e0000000-0000-0000-0000-000000000202',
        '00000000-0000-0000-0000-000000000020', 'a0000000-0000-0000-0000-000000000004', 'shipment.delivered',
        'https://wms.agro-pol.example/in',
        '{"schema":"nexlify.webhook.v1","id":"a0000000-0000-0000-0000-000000000004","type":"shipment.delivered","data":{"orderNumber":"ZAM/2026/11/0040","inFull":true}}',
        'DELIVERED', 1, 8, 200, 98, NULL, NULL, now() - interval '6 days'),
       ('f0000000-0000-0000-0000-000000000005', 'e0000000-0000-0000-0000-000000000101',
        '00000000-0000-0000-0000-000000000010', 'a0000000-0000-0000-0000-000000000005', 'order.status_changed',
        'https://erp.hurtownia-baltyk.example/nexlify/webhooks',
        '{"schema":"nexlify.webhook.v1","id":"a0000000-0000-0000-0000-000000000005","type":"order.status_changed","data":{"orderNumber":"ZAM/2026/11/0042","from":"SHIPPED","to":"DELIVERED"}}',
        'DELIVERED', 1, 8, 200, 121, NULL, NULL, now() - interval '1 day');

INSERT INTO export_jobs (id, company_id, kind, period, format, file_name, content, size_kb, status, created_at)
VALUES ('b0000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000020', 'INVOICES', '10.2026', 'CSV',
        'faktury_2026-10.csv', convert_to('number;issuedAt;gross.amount' || chr(13) || chr(10)
            || 'FV/2026/10/0012;2026-10-14T10:00:00Z;12300.00' || chr(13) || chr(10), 'UTF8'), 1, 'READY',
        now() - interval '25 days'),
       ('b0000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', 'ORDERS', '10.2026', 'CSV',
        'zamowienia_2026-10.csv', convert_to('number;createdAt;status' || chr(13) || chr(10)
            || 'ZAM/2026/10/0031;2026-10-09T08:12:00Z;COMPLETED' || chr(13) || chr(10), 'UTF8'), 1, 'READY',
        now() - interval '25 days'),
       ('b0000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'STOCK',
        to_char(now() - interval '5 days', 'DD.MM.YYYY'), 'CSV', 'stany_' || to_char(now() - interval '5 days', 'YYYY-MM-DD') || '.csv',
        convert_to('sku;available' || chr(13) || chr(10) || 'ON-4471;1240' || chr(13) || chr(10), 'UTF8'), 1, 'READY',
        now() - interval '5 days');
