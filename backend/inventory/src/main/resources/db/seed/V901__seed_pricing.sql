-- Dev-only pricing demo data (profile local), consistent with frontend catalog/seller-pricing-fixtures.ts and
-- orders/buyer-docs-fixtures.ts (agreements). Seller Agro-Pol (…020) sells to Hurtownia Bałtyk (…010).
-- Periods are relative to the migration date so statuses stay meaningful (ACTIVE / EXPIRING / DRAFT).

INSERT INTO pricing_buyers (company_id, name) VALUES
 ('00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.'),
 ('00000000-0000-0000-0000-000000000030', 'Mega-Trade S.A.');

-- Markup rules: default 25 %, category "Chemia" 30 % (min margin 8 %), product rule for FS-23-500.
INSERT INTO markup_rules (id, seller_company_id, scope, target, markup_pct, min_margin_pct, rounding, example_cost, created_at, updated_at) VALUES
 ('60000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'category', 'Chemia', 30, 8, '0.10', 24.60, now() - interval '60 days', now() - interval '60 days'),
 ('60000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', 'product', '30000000-0000-0000-0000-000000000001', 18, 5, '0.10', 14.80, now() - interval '59 days', now() - interval '20 days'),
 ('60000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000020', 'all', NULL, 25, 5, '0.05', 14.80, now() - interval '58 days', now() - interval '58 days'),
 ('60000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000030', 'all', NULL, 25, 5, '0.05', 12.10, now() - interval '58 days', now() - interval '58 days');

-- Price lists: one active for Hurtownia Bałtyk, one draft for next quarter.
INSERT INTO price_lists (id, seller_company_id, name, buyers, valid_from, valid_to, draft, created_at, updated_at) VALUES
 ('61000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'Hurt Pomorze', '["Hurtownia Bałtyk sp. z o.o."]', current_date - 25, current_date + 66, FALSE, now() - interval '26 days', now() - interval '26 days'),
 ('61000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', 'Q1 2027 (szkic)', '[]', current_date + 36, NULL, TRUE, now() - interval '3 days', now() - interval '3 days');

INSERT INTO price_list_items (price_list_id, position, offer_id, net_price) VALUES
 ('61000000-0000-0000-0000-000000000001', 0, '30000000-0000-0000-0000-000000000001', 22.90),
 ('61000000-0000-0000-0000-000000000001', 1, '30000000-0000-0000-0000-000000000007', 22.50),
 ('61000000-0000-0000-0000-000000000001', 2, '30000000-0000-0000-0000-000000000004', 2.80),
 ('61000000-0000-0000-0000-000000000002', 0, '30000000-0000-0000-0000-000000000001', 23.50),
 ('61000000-0000-0000-0000-000000000002', 1, '30000000-0000-0000-0000-000000000008', 37.90),
 ('61000000-0000-0000-0000-000000000002', 2, '30000000-0000-0000-0000-000000000012', 20.90);

-- Contracts with Hurtownia Bałtyk: one long-running, one expiring soon (buyer sees EXPIRING).
-- Seeded numbers use the UM/yyyy/nnnn form so they never collide with UM/yyyy/MM/nnnn from DocumentNumbering.
INSERT INTO price_contracts (id, seller_company_id, number, buyer_name, buyer_company_id, valid_from, valid_to, ended, signed_by, terms, created_at, updated_at) VALUES
 ('62000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000020', 'UM/2026/0012', 'Hurtownia Bałtyk sp. z o.o.', '00000000-0000-0000-0000-000000000010', current_date - 24, current_date + 126, FALSE, 'Anna Kowalska · Marek Wiśniewski', 'Cena stała netto, dostawa wg wyceny platformy, płatność w oknie 48 godz.', now() - interval '29 days', now() - interval '21 days'),
 ('62000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000020', 'UM/2026/0009', 'Hurtownia Bałtyk sp. z o.o.', '00000000-0000-0000-0000-000000000010', current_date - 55, current_date + 39, FALSE, 'Anna Kowalska · Katarzyna Lis', 'Cena stała netto, aneks do przedłużenia do końca okresu.', now() - interval '58 days', now() - interval '58 days');

INSERT INTO price_contract_lines (contract_id, position, offer_id, net_price, min_qty) VALUES
 ('62000000-0000-0000-0000-000000000001', 0, '30000000-0000-0000-0000-000000000001', 16.50, 400),
 ('62000000-0000-0000-0000-000000000001', 1, '30000000-0000-0000-0000-000000000008', 36.90, 120),
 ('62000000-0000-0000-0000-000000000002', 0, '30000000-0000-0000-0000-000000000007', 21.00, 100),
 ('62000000-0000-0000-0000-000000000002', 1, '30000000-0000-0000-0000-000000000009', 64.00, 24);

INSERT INTO price_contract_history (contract_id, position, at, by_user, event, subject) VALUES
 ('62000000-0000-0000-0000-000000000001', 0, now() - interval '29 days', 'Marek Wiśniewski', 'created', NULL),
 ('62000000-0000-0000-0000-000000000001', 1, now() - interval '21 days', 'Marek Wiśniewski', 'lineAdded', 'Środek czyszczący ChemPol Pro 5 l'),
 ('62000000-0000-0000-0000-000000000002', 0, now() - interval '58 days', 'Marek Wiśniewski', 'created', NULL);

-- Audited margin exception for the floor cleaner (cost 28.70, price 29.90 → margin 4.0 %).
INSERT INTO offer_margin_overrides (id, offer_id, reason, valid_until, comment, net_price, approved_by, approved_at) VALUES
 ('63000000-0000-0000-0000-000000000001', '30000000-0000-0000-0000-000000000010', 'CLEARANCE', current_date + 30, 'Wyprzedaż starej etykiety przed zmianą opakowania.', 29.90, 'J. Wiśniewski', now() - interval '5 days');

-- Price history of FS-23-500 and CP-ODT-10 (besides the 'created' rows from V900).
INSERT INTO offer_price_history (id, offer_id, at, net_price, source, by_user, event) VALUES
 (md5('oph-pricing-1')::uuid, '30000000-0000-0000-0000-000000000001', now() - interval '16 days', 25.40, 'MANUAL', 'Marek Wiśniewski', 'manual'),
 (md5('oph-pricing-2')::uuid, '30000000-0000-0000-0000-000000000001', now() - interval '2 days', 24.90, 'MANUAL', 'Marek Wiśniewski', 'tiers'),
 (md5('oph-pricing-3')::uuid, '30000000-0000-0000-0000-000000000009', now() - interval '10 days', 71.00, 'MARKUP_RULE', 'Marek Wiśniewski', 'rule'),
 (md5('oph-pricing-4')::uuid, '30000000-0000-0000-0000-000000000010', now() - interval '5 days', 29.90, 'MANUAL', 'J. Wiśniewski', 'override');
