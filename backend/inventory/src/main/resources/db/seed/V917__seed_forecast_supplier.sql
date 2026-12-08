-- Dev-only demo data (profile local), WS-5: a second supplier of Agro-Pol (…020), "Pak-Serwis sp. z o.o.", so the
-- purchase-price history compares suppliers and links lead to an existing counterparty card. ON CONFLICT DO NOTHING.
-- The NIP has a valid checksum (weights 6,5,7,2,3,4,5,6,7 mod 11) and differs from the other seeds.
INSERT INTO counterparties (id, company_id, name, short_name, nip, street, postal_code, city, country, email, phone,
    is_customer, is_supplier, payment_term_days, discount_pct, status, created_at, created_by, updated_at, updated_by)
VALUES
 ('91700000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'Pak-Serwis sp. z o.o.',
  'Pak-Serwis', '5260250995', 'ul. Magazynowa 3', '60-001', 'Poznań', 'PL', 'zamowienia@pak-serwis.example',
  '+48 61 555 04 04', FALSE, TRUE, 21, 0.00, 'ACTIVE', '2026-12-08 09:00+01', 'demo', '2026-12-08 09:00+01', 'demo')
ON CONFLICT DO NOTHING;
