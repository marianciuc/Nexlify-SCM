-- Dev-only demo data (profile `local`, repeatable, idempotent) for cash desk and settlements (WS-4) of Agro-Pol (…020):
-- the three counterparties of inventory V914 (91400000-…001 Hurtownia Północ, …002 Sklep Nadmorski, …003 Dostawca Rolny)
-- as snapshots, cash register K1 with KP/KW and a closed report RK, a bank transfer settling the seeded advance invoice
-- FZ/2026/12/0001 (91600000-…002), an unallocated cash payment (an overpayment, "Do wyjaśnienia") and an overdue supplier
-- invoice partly paid. Ids 917…; every insert is ON CONFLICT DO NOTHING. Rows that depend on another seeded row are
-- inserted only when that row exists (a stand that already holds a register K1 or a number PB/2026/00001 under other ids
-- keeps its own data and gets none of ours); sequences only ever grow (GREATEST). No cross-schema reads: the values of the
-- counterparties are copied from V914. No overdue receivable here: it needs a seeded FV with lines and KSeF, e15 makes one.

-- ------------------------------------------------------------------------------------ counterparty snapshots
INSERT INTO counterparty_snapshots (company_id, counterparty_id, name, nip, street, postal_code, city, country,
    is_customer, is_supplier, status, payment_term_days, refreshed_at)
VALUES
 ('00000000-0000-0000-0000-000000000020', '91400000-0000-0000-0000-000000000001', 'Hurtownia Północ sp. z o.o.',
  '5841234561', 'ul. Portowa 12', '70-001', 'Szczecin', 'PL', TRUE, FALSE, 'ACTIVE', 21, '2026-12-02 09:00+01'),
 ('00000000-0000-0000-0000-000000000020', '91400000-0000-0000-0000-000000000002', 'Sklep Nadmorski Anna Lis',
  '7310098764', 'ul. Morska 4', '78-100', 'Kołobrzeg', 'PL', TRUE, FALSE, 'ACTIVE', 14, '2026-12-02 09:00+01'),
 ('00000000-0000-0000-0000-000000000020', '91400000-0000-0000-0000-000000000003', 'Dostawca Rolny sp. z o.o.',
  '8126674315', 'ul. Polna 7', '64-000', 'Kościan', 'PL', FALSE, TRUE, 'ACTIVE', 30, '2026-12-02 09:00+01')
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------ cash register K1
INSERT INTO cash_registers (id, company_id, code, name, currency, opening_date, opening_balance, balance, status, note,
    created_at, created_by_email, version)
VALUES ('91700000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'K1', 'Kasa główna', 'PLN',
    DATE '2026-12-01', 2000.00, 2650.00, 'ACTIVE', NULL, '2026-12-01 08:00+01', 'demo', 0)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------ payments
-- PB/2026/00001: transfer IN 1 000,00 from Hurtownia Północ, allocated to the advance invoice.
INSERT INTO payment_entries (id, company_id, number, direction, method, purpose, amount, allocated_amount, payment_date,
    counterparty_id, counterparty_name, counterparty_nip, counterparty_address, description, status, created_at,
    created_by_email, version)
VALUES ('91700000-0000-0000-0000-000000000011', '00000000-0000-0000-0000-000000000020', 'PB/2026/00001', 'IN',
    'BANK_TRANSFER', 'COUNTERPARTY', 1000.00, 0, DATE '2026-12-02',
    '91400000-0000-0000-0000-000000000001', 'Hurtownia Północ sp. z o.o.', '5841234561',
    'ul. Portowa 12, 70-001 Szczecin', 'Zaliczka FZ/2026/12/0001', 'POSTED', '2026-12-02 12:00+01', 'demo', 0)
ON CONFLICT DO NOTHING;

-- KP/K1/2026/0001: 800,00 cash from Sklep Nadmorski, not allocated (an overpayment).
INSERT INTO payment_entries (id, company_id, number, direction, method, purpose, amount, allocated_amount, payment_date,
    register_id, counterparty_id, counterparty_name, counterparty_nip, counterparty_address, description, status,
    created_at, created_by_email, version)
SELECT '91700000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000020', 'KP/K1/2026/0001', 'IN', 'CASH',
    'COUNTERPARTY', 800.00, 0, DATE '2026-12-02', r.id, '91400000-0000-0000-0000-000000000002',
    'Sklep Nadmorski Anna Lis', '7310098764', 'ul. Morska 4, 78-100 Kołobrzeg', 'Wpłata gotówkowa', 'POSTED',
    '2026-12-02 12:30+01', 'demo', 0
FROM cash_registers r WHERE r.id = '91700000-0000-0000-0000-000000000001'
ON CONFLICT DO NOTHING;

-- KW/K1/2026/0001: 150,00 office supplies.
INSERT INTO payment_entries (id, company_id, number, direction, method, purpose, amount, allocated_amount, payment_date,
    register_id, party_name, description, status, created_at, created_by_email, version)
SELECT '91700000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000020', 'KW/K1/2026/0001', 'OUT', 'CASH',
    'OTHER', 150.00, 0, DATE '2026-12-02', r.id, 'Papirus', 'Materiały biurowe', 'POSTED', '2026-12-02 13:00+01', 'demo', 0
FROM cash_registers r WHERE r.id = '91700000-0000-0000-0000-000000000001'
ON CONFLICT DO NOTHING;

-- PB/2026/00002: transfer OUT 1 000,00 to Dostawca Rolny on 2026-11-25, allocated to DR/11/2026/118.
INSERT INTO payment_entries (id, company_id, number, direction, method, purpose, amount, allocated_amount, payment_date,
    counterparty_id, counterparty_name, counterparty_nip, counterparty_address, description, status, created_at,
    created_by_email, version)
VALUES ('91700000-0000-0000-0000-000000000014', '00000000-0000-0000-0000-000000000020', 'PB/2026/00002', 'OUT',
    'BANK_TRANSFER', 'COUNTERPARTY', 1000.00, 0, DATE '2026-11-25',
    '91400000-0000-0000-0000-000000000003', 'Dostawca Rolny sp. z o.o.', '8126674315', 'ul. Polna 7, 64-000 Kościan',
    'Częściowa zapłata DR/11/2026/118', 'POSTED', '2026-11-25 10:00+01', 'demo', 0)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------ supplier invoice
INSERT INTO purchase_invoices (id, company_id, kind, counterparty_id, counterparty_name, counterparty_nip, number,
    issue_date, received_date, due_date, net, vat, gross, split_payment, adjustments_amount, settled_amount, note,
    status, created_at, created_by_email, version)
VALUES ('91700000-0000-0000-0000-000000000041', '00000000-0000-0000-0000-000000000020', 'INVOICE',
    '91400000-0000-0000-0000-000000000003', 'Dostawca Rolny sp. z o.o.', '8126674315', 'DR/11/2026/118',
    DATE '2026-11-05', DATE '2026-11-06', DATE '2026-11-20', 4000.00, 920.00, 4920.00, FALSE, 0, 0,
    'Nawóz, dostawa listopadowa', 'REGISTERED', '2026-11-06 09:00+01', 'demo', 0)
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------ allocations
INSERT INTO payment_allocations (id, company_id, payment_id, target_type, invoice_id, amount, status, origin, created_at,
    created_by_email)
SELECT '91700000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000020', p.id, 'SALES_INVOICE', i.id,
    1000.00, 'LIVE', 'ADVANCE_INVOICE', '2026-12-02 12:00+01', 'demo'
FROM payment_entries p, invoices i
WHERE p.id = '91700000-0000-0000-0000-000000000011' AND i.id = '91600000-0000-0000-0000-000000000002'
ON CONFLICT DO NOTHING;

INSERT INTO payment_allocations (id, company_id, payment_id, target_type, purchase_invoice_id, amount, status, origin,
    created_at, created_by_email)
SELECT '91700000-0000-0000-0000-000000000022', '00000000-0000-0000-0000-000000000020', p.id, 'PURCHASE_INVOICE', i.id,
    1000.00, 'LIVE', 'USER', '2026-11-25 10:00+01', 'demo'
FROM payment_entries p, purchase_invoices i
WHERE p.id = '91700000-0000-0000-0000-000000000014' AND i.id = '91700000-0000-0000-0000-000000000041'
ON CONFLICT DO NOTHING;

-- Cached amounts of the seed's own documents are set from the LIVE allocations that exist (invariant M3), never from the
-- seed's intent: a stand that kept its own PB/2026/00002 (or a broken earlier run of this seed) holds none of our
-- allocations, and its rows must say so. Inserted rows start at 0; this block also repairs rows an earlier version of this
-- file wrote with a figure whose allocation was skipped. Only the seed's own ids are touched.
UPDATE invoices i SET settled_amount = COALESCE((
    SELECT SUM(CASE WHEN p.direction = 'IN' THEN a.amount ELSE -a.amount END)
    FROM payment_allocations a JOIN payment_entries p ON p.id = a.payment_id
    WHERE a.status = 'LIVE' AND a.invoice_id = i.id), 0)
WHERE i.id = '91600000-0000-0000-0000-000000000002';

UPDATE purchase_invoices i SET settled_amount = COALESCE((
    SELECT SUM(CASE WHEN p.direction = 'OUT' THEN a.amount ELSE -a.amount END)
    FROM payment_allocations a JOIN payment_entries p ON p.id = a.payment_id
    WHERE a.status = 'LIVE' AND a.purchase_invoice_id = i.id), 0)
WHERE i.id = '91700000-0000-0000-0000-000000000041';

UPDATE payment_entries p SET allocated_amount =
    COALESCE((SELECT SUM(a.amount) FROM payment_allocations a WHERE a.status = 'LIVE' AND a.payment_id = p.id), 0)
  + COALESCE((SELECT SUM(a.amount) FROM payment_allocations a WHERE a.status = 'LIVE' AND a.target_payment_id = p.id), 0)
WHERE p.id IN ('91700000-0000-0000-0000-000000000011', '91700000-0000-0000-0000-000000000012',
               '91700000-0000-0000-0000-000000000013', '91700000-0000-0000-0000-000000000014');

-- ------------------------------------------------------------------------------------ cash report
-- RK/K1/2026/001 for 01.12-02.12: 2 000,00 + 800,00 - 150,00 = 2 650,00 (two documents).
INSERT INTO cash_reports (id, company_id, register_id, number, period_from, period_to, opening_balance, total_in,
    total_out, closing_balance, document_count, status, closed_at, closed_by_email, version)
SELECT '91700000-0000-0000-0000-000000000031', '00000000-0000-0000-0000-000000000020', r.id, 'RK/K1/2026/001',
    DATE '2026-12-01', DATE '2026-12-02', 2000.00, 800.00, 150.00, 2650.00, 2, 'CLOSED', '2026-12-02 18:00+01', 'demo', 0
FROM cash_registers r WHERE r.id = '91700000-0000-0000-0000-000000000001'
  AND EXISTS (SELECT 1 FROM payment_entries WHERE id = '91700000-0000-0000-0000-000000000012')
  AND EXISTS (SELECT 1 FROM payment_entries WHERE id = '91700000-0000-0000-0000-000000000013')
ON CONFLICT DO NOTHING;

-- ------------------------------------------------------------------------------------ numbering (only grows)
INSERT INTO settlement_sequences (company_id, series, year, last_no) VALUES
 ('00000000-0000-0000-0000-000000000020', 'KP/K1', 2026, 1),
 ('00000000-0000-0000-0000-000000000020', 'KW/K1', 2026, 1),
 ('00000000-0000-0000-0000-000000000020', 'RK/K1', 2026, 1),
 ('00000000-0000-0000-0000-000000000020', 'PB', 2026, 2)
ON CONFLICT (company_id, series, year) DO UPDATE SET last_no = GREATEST(settlement_sequences.last_no, EXCLUDED.last_no);

-- ------------------------------------------------------------------------------------ finance audit
INSERT INTO finance_audit (id, company_id, at, actor_email, action, entity_type, entity_id, entity_number, details)
SELECT a.id, '00000000-0000-0000-0000-000000000020', a.at, 'demo', a.action, a.entity_type, a.entity_id, a.entity_number,
    a.details::jsonb
FROM (VALUES
 ('91700000-0000-0000-0000-000000000051'::uuid, TIMESTAMPTZ '2026-12-01 08:00+01', 'REGISTER_CREATED', 'CASH_REGISTER',
  '91700000-0000-0000-0000-000000000001'::uuid, 'K1', '{"openingBalance":"2000.00"}'),
 ('91700000-0000-0000-0000-000000000052'::uuid, TIMESTAMPTZ '2026-12-02 12:00+01', 'PAYMENT_POSTED', 'PAYMENT',
  '91700000-0000-0000-0000-000000000011'::uuid, 'PB/2026/00001', '{"amount":"1000.00","direction":"IN"}'),
 ('91700000-0000-0000-0000-000000000053'::uuid, TIMESTAMPTZ '2026-12-02 12:00+01', 'ALLOCATION_CREATED', 'ALLOCATION',
  '91700000-0000-0000-0000-000000000021'::uuid, 'PB/2026/00001', '{"amount":"1000.00","origin":"ADVANCE_INVOICE"}'),
 ('91700000-0000-0000-0000-000000000054'::uuid, TIMESTAMPTZ '2026-12-02 12:30+01', 'PAYMENT_POSTED', 'PAYMENT',
  '91700000-0000-0000-0000-000000000012'::uuid, 'KP/K1/2026/0001', '{"amount":"800.00","direction":"IN"}'),
 ('91700000-0000-0000-0000-000000000055'::uuid, TIMESTAMPTZ '2026-12-02 13:00+01', 'PAYMENT_POSTED', 'PAYMENT',
  '91700000-0000-0000-0000-000000000013'::uuid, 'KW/K1/2026/0001', '{"amount":"150.00","direction":"OUT"}'),
 ('91700000-0000-0000-0000-000000000056'::uuid, TIMESTAMPTZ '2026-12-02 18:00+01', 'REPORT_CLOSED', 'CASH_REPORT',
  '91700000-0000-0000-0000-000000000031'::uuid, 'RK/K1/2026/001', '{"closingBalance":"2650.00"}'),
 ('91700000-0000-0000-0000-000000000057'::uuid, TIMESTAMPTZ '2026-11-06 09:00+01', 'PURCHASE_INVOICE_REGISTERED',
  'PURCHASE_INVOICE', '91700000-0000-0000-0000-000000000041'::uuid, 'DR/11/2026/118', '{"gross":"4920.00"}'),
 ('91700000-0000-0000-0000-000000000058'::uuid, TIMESTAMPTZ '2026-11-25 10:00+01', 'PAYMENT_POSTED', 'PAYMENT',
  '91700000-0000-0000-0000-000000000014'::uuid, 'PB/2026/00002', '{"amount":"1000.00","direction":"OUT"}'),
 ('91700000-0000-0000-0000-000000000059'::uuid, TIMESTAMPTZ '2026-11-25 10:00+01', 'ALLOCATION_CREATED', 'ALLOCATION',
  '91700000-0000-0000-0000-000000000022'::uuid, 'PB/2026/00002', '{"amount":"1000.00","origin":"USER"}')
) AS a(id, at, action, entity_type, entity_id, entity_number, details)
WHERE EXISTS (SELECT 1 FROM payment_entries WHERE id = a.entity_id)
   OR EXISTS (SELECT 1 FROM cash_registers WHERE id = a.entity_id)
   OR EXISTS (SELECT 1 FROM cash_reports WHERE id = a.entity_id)
   OR EXISTS (SELECT 1 FROM purchase_invoices WHERE id = a.entity_id)
   OR EXISTS (SELECT 1 FROM payment_allocations WHERE id = a.entity_id)
ON CONFLICT DO NOTHING;
