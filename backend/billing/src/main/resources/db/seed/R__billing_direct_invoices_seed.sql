-- Dev-only demo data (profile `local`, repeatable, idempotent) for direct invoicing (WS-3) of Agro-Pol (…020) on its
-- demo sales order ZS/2026/12/0001 (inventory V914, id 91400000-…030, counterparty 91400000-…001, both lines 23 %):
-- invoice and KSeF settings, one pro forma and one ACCEPTED advance invoice. Ids 916…; every insert is ON CONFLICT DO
-- NOTHING and the structured address is filled only where it is empty. No certificate: the fake KSeF mode needs none and
-- `credentials()` generates one on first real use. The advance has no stored FA(3) document: it is built on first read
-- (XML download, a correction of the advance, a settlement invoice) from the order of inventory.

UPDATE company_profiles SET street = 'ul. Rolnicza 7', postal_code = '70-001', city = 'Szczecin', country = 'PL'
WHERE company_id = '00000000-0000-0000-0000-000000000020' AND street IS NULL;

INSERT INTO invoice_settings (company_id, default_payment_method, updated_at, updated_by, version)
VALUES ('00000000-0000-0000-0000-000000000020', 'PRZELEW', '2026-12-02 09:00+01', 'demo', 0)
ON CONFLICT DO NOTHING;

INSERT INTO ksef_settings (company_id, enabled, environment, context_nip, send_without_nip, updated_at, updated_by, version)
VALUES ('00000000-0000-0000-0000-000000000020', TRUE, 'TEST', '7122903451', FALSE, '2026-12-02 09:00+01', 'demo', 0)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------------------ pro forma
INSERT INTO invoices (id, number, kind, status, issuer_company_id, issuer_name, issuer_nip, issuer_address, issuer_iban,
    issuer_street, issuer_postal_code, issuer_city, issuer_country, seller_name,
    buyer_name, buyer_nip, buyer_address, buyer_street, buyer_postal_code, buyer_city, buyer_country, buyer_counterparty_id,
    source_type, sales_order_id, sales_order_number, issued_at, sale_date, due_at, payment_term_days, payment_method,
    net_amount, vat_amount, gross_amount, paid_amount, credited_amount, ksef_status, version)
VALUES ('91600000-0000-0000-0000-000000000001', 'PRO/2026/12/0001', 'PROFORMA', 'ISSUED',
    '00000000-0000-0000-0000-000000000020', 'Agro-Pol S.A.', '7122903451', 'ul. Rolnicza 7, 70-001 Szczecin',
    'PL84101010230000261395123456', 'ul. Rolnicza 7', '70-001', 'Szczecin', 'PL', 'Agro-Pol S.A.',
    'Hurtownia Północ sp. z o.o.', '5841234561', 'ul. Portowa 12, 70-001 Szczecin', 'ul. Portowa 12', '70-001', 'Szczecin',
    'PL', '91400000-0000-0000-0000-000000000001',
    'SALES_ORDER', '91400000-0000-0000-0000-000000000030', 'ZS/2026/12/0001', '2026-12-02 10:00+01', DATE '2026-12-02',
    '2026-12-23 00:00+01', 21, 'PRZELEW', 1330.00, 305.90, 1635.90, 0, 0, 'NOT_APPLICABLE', 0)
ON CONFLICT DO NOTHING;

INSERT INTO invoice_lines (id, invoice_id, line_no, sku, name, quantity, unit, unit_price_net, vat_rate, net_amount,
    vat_amount, gross_amount, sales_order_line_id, product_id, vat_code, base_quantity)
VALUES
 ('91600000-0000-0000-0000-000000000011', '91600000-0000-0000-0000-000000000001', 1, 'FS-23-500',
  'Folia stretch 23 µm, 500 mm, 2,4 kg', 60, 'szt.', 18.0500, 23, 1083.00, 249.09, 1332.09,
  '91400000-0000-0000-0000-000000000031', '30000000-0000-0000-0000-000000000001', '23', 60),
 ('91600000-0000-0000-0000-000000000012', '91600000-0000-0000-0000-000000000001', 2, 'RN-M-100',
  'Rękawice nitrylowe M, 100 szt.', 10, 'szt.', 24.7000, 23, 247.00, 56.81, 303.81,
  '91400000-0000-0000-0000-000000000032', '30000000-0000-0000-0000-000000000007', '23', 10)
ON CONFLICT DO NOTHING;

INSERT INTO invoice_rate_totals (invoice_id, vat_code, net, vat, gross)
VALUES ('91600000-0000-0000-0000-000000000001', '23', 1330.00, 305.90, 1635.90)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------ advance (ZAL), ACCEPTED
INSERT INTO invoices (id, number, kind, status, issuer_company_id, issuer_name, issuer_nip, issuer_address, issuer_iban,
    issuer_street, issuer_postal_code, issuer_city, issuer_country, seller_name,
    buyer_name, buyer_nip, buyer_address, buyer_street, buyer_postal_code, buyer_city, buyer_country, buyer_counterparty_id,
    source_type, sales_order_id, sales_order_number, issued_at, sale_date, advance_paid_at, due_at, payment_term_days,
    payment_method, fa_kind, net_amount, vat_amount, gross_amount, paid_amount, credited_amount,
    ksef_status, ksef_number, ksef_reference, ksef_accepted_at, version)
VALUES ('91600000-0000-0000-0000-000000000002', 'FZ/2026/12/0001', 'ADVANCE', 'ISSUED',
    '00000000-0000-0000-0000-000000000020', 'Agro-Pol S.A.', '7122903451', 'ul. Rolnicza 7, 70-001 Szczecin',
    'PL84101010230000261395123456', 'ul. Rolnicza 7', '70-001', 'Szczecin', 'PL', 'Agro-Pol S.A.',
    'Hurtownia Północ sp. z o.o.', '5841234561', 'ul. Portowa 12, 70-001 Szczecin', 'ul. Portowa 12', '70-001', 'Szczecin',
    'PL', '91400000-0000-0000-0000-000000000001',
    'SALES_ORDER', '91400000-0000-0000-0000-000000000030', 'ZS/2026/12/0001', '2026-12-02 11:00+01', DATE '2026-12-02',
    DATE '2026-12-02', '2026-12-23 00:00+01', 21, 'PRZELEW', 'ZAL', 813.01, 186.99, 1000.00, 0, 0,
    'ACCEPTED', '7122903451-20261202-5EED00000001-CC', 'FAKE-INVOICE-SEED-0001', '2026-12-02 11:00:05+01', 0)
ON CONFLICT DO NOTHING;

INSERT INTO invoice_lines (id, invoice_id, line_no, name, quantity, unit, unit_price_net, vat_rate, net_amount,
    vat_amount, gross_amount, vat_code)
VALUES ('91600000-0000-0000-0000-000000000013', '91600000-0000-0000-0000-000000000002', 1,
    'Zaliczka na poczet zamówienia ZS/2026/12/0001 (23 %)', 1, 'usł.', 813.0100, 23, 813.01, 186.99, 1000.00, '23')
ON CONFLICT DO NOTHING;

INSERT INTO invoice_rate_totals (invoice_id, vat_code, net, vat, gross)
VALUES ('91600000-0000-0000-0000-000000000002', '23', 813.01, 186.99, 1000.00)
ON CONFLICT DO NOTHING;

INSERT INTO ksef_submissions (id, invoice_id, company_id, state, attempts, status_retries, first_attempt_at,
    next_attempt_at, session_ref, invoice_ref, created_at, updated_at, version)
VALUES ('91600000-0000-0000-0000-000000000021', '91600000-0000-0000-0000-000000000002',
    '00000000-0000-0000-0000-000000000020', 'DONE', 0, 0, '2026-12-02 11:00:01+01', '2026-12-02 11:00:05+01',
    'FAKE-SESSION-SEED-0001', 'FAKE-INVOICE-SEED-0001', '2026-12-02 11:00+01', '2026-12-02 11:00:05+01', 0)
ON CONFLICT DO NOTHING;

INSERT INTO invoice_documents (invoice_id, doc_kind, content, sha256, created_at)
SELECT '91600000-0000-0000-0000-000000000002', 'UPO', d.c, encode(sha256(d.c), 'hex'), '2026-12-02 11:00:05+01'
FROM (SELECT convert_to('<?xml version="1.0" encoding="UTF-8"?>' || chr(10) || '<UPO fake="true"><NumerReferencyjnySesji>'
    || 'FAKE-SESSION-SEED-0001</NumerReferencyjnySesji><NumerKSeFDokumentu>7122903451-20261202-5EED00000001-CC</NumerKSeFDokumentu>'
    || '<SkrotDokumentu>5EED00000001</SkrotDokumentu></UPO>' || chr(10), 'UTF8') AS c) d
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------------------- numbering
INSERT INTO invoice_sequences (issuer_company_id, series, period, last_no)
VALUES ('00000000-0000-0000-0000-000000000020', 'PRO', '2026-12', 1),
       ('00000000-0000-0000-0000-000000000020', 'FZ', '2026-12', 1)
ON CONFLICT (issuer_company_id, series, period)
DO UPDATE SET last_no = GREATEST(invoice_sequences.last_no, EXCLUDED.last_no);
