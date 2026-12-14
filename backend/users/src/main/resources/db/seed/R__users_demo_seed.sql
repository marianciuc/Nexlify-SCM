-- Demo seed (profile `local` only: spring.flyway.locations += classpath:db/seed).
-- Repeatable + idempotent (ON CONFLICT DO NOTHING) so future versioned migrations stay in order on dev databases.
-- Company ids are the shared demo identities of docs/contracts/backend-implementation-brief.md.
-- Every demo user's password: Demo1234!  (BCrypt cost 10)

-- ------------------------------------------------------------------------------------------- companies
INSERT INTO companies (id, legal_name, trade_name, tax_id, email, phone, verification_status, capabilities,
                       requested_capabilities, kyb_tier, verified_at, reverify_at, street, postal_code, city,
                       invoice_email, payments_terms_days, ksef, bank_iban, bank_name, bank_whitelist, buyer_tier,
                       buyer_score, seller_score, regon, krs, legal_form, created_at)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'Nexlify Platform sp. z o.o.', 'Nexlify', '5252812355', 'kontakt@nexlify.pl',
     '+48 91 000 00 01', 'VERIFIED', 'PLATFORM,CARRY', '', 'LOW', now() - interval '400 days', current_date + 330,
     'ul. Wały Chrobrego 1', '70-500', 'Szczecin', 'faktury@nexlify.pl', 14, true,
     'PL61109010140000071219812874', 'Santander Bank Polska', 'MATCH', NULL, NULL, NULL, '325000000', '0000812345',
     'sp. z o.o.', now() - interval '400 days'),
    ('00000000-0000-0000-0000-000000000010', 'Hurtownia Bałtyk sp. z o.o.', 'Hurtownia Bałtyk', '5833012343',
     'biuro@baltyk.pl', '+48 58 300 10 10', 'VERIFIED', 'BUY', 'BUY', 'LOW', now() - interval '120 days',
     current_date + 245, 'ul. Długie Pobrzeże 12', '80-888', 'Gdańsk', 'faktury@baltyk.pl', 30, true,
     'PL27114020040000300201355387', 'mBank S.A.', 'MATCH', 'A', 82, NULL, '325841027', '0000234567', 'sp. z o.o.',
     now() - interval '130 days'),
    ('00000000-0000-0000-0000-000000000020', 'Agro-Pol S.A.', 'Agro-Pol', '7122903451', 'biuro@agropol.pl',
     '+48 91 400 20 20', 'VERIFIED', 'SELL', 'SELL', 'LOW', now() - interval '200 days', current_date + 165,
     'ul. Rolnicza 7', '70-001', 'Szczecin', 'faktury@agropol.pl', 14, true, 'PL84101010230000261395123456',
     'PKO Bank Polski', 'MATCH', NULL, NULL, 88, '328513004', '0000345678', 'S.A.', now() - interval '210 days'),
    ('00000000-0000-0000-0000-000000000030', 'Mega-Trade sp. z o.o.', 'Mega-Trade', '7781405674', 'biuro@megatrade.pl',
     '+48 61 500 30 30', 'VERIFIED', 'BUY,SELL', 'BUY,SELL', 'MEDIUM', now() - interval '60 days', current_date + 20,
     'ul. Głogowska 210', '60-104', 'Poznań', 'faktury@megatrade.pl', 21, false, 'PL10105000997603123456789123',
     'ING Bank Śląski', 'MATCH', 'B', 64, 71, '327781410', '0000456789', 'sp. z o.o.', now() - interval '70 days'),
    ('00000000-0000-0000-0000-000000000040', 'Hurtownia Bracia Nowak sp. j.', 'Hurtownia Bracia Nowak', '9591183208',
     'biuro@braci-nowak.pl', '+48 48 360 40 40', 'PENDING', '', 'BUY', NULL, NULL, NULL, 'ul. Przemysłowa 14', '26-600',
     'Radom', 'faktury@braci-nowak.pl', 14, false, 'PL34109010140000071219812875', 'Bank Pekao S.A.', 'MATCH', NULL,
     NULL, NULL, NULL, NULL, NULL, now() - interval '2 days'),
    ('00000000-0000-0000-0000-000000000050', 'Pomorze Bud sp. z o.o.', 'Pomorze Bud', '5830000026',
     'biuro@pomorzebud.pl', '+48 58 600 50 50', 'PENDING', '', 'BUY,SELL', NULL, NULL, NULL, 'ul. Portowa 3', '81-350',
     'Gdynia', 'faktury@pomorzebud.pl', 14, false, 'PL20102055581111123456789012', 'PKO Bank Polski', 'MATCH', NULL,
     NULL, NULL, NULL, NULL, NULL, now() - interval '1 day'),
    ('00000000-0000-0000-0000-000000000060', 'Likwidator Trade sp. z o.o.', 'Likwidator Trade', '2040000036',
     'biuro@likwidator.pl', '+48 22 700 60 60', 'PENDING', '', 'BUY', NULL, NULL, NULL, 'ul. Smutna 1', '00-001',
     'Warszawa', 'faktury@likwidator.pl', 14, false, 'PL48105000997603123456780000', 'ING Bank Śląski', 'MISMATCH',
     NULL, NULL, NULL, NULL, NULL, NULL, now() - interval '5 hours')
ON CONFLICT DO NOTHING;

-- WS-0: every demo company on MAGAZYN_PRO + MARKET (as V13 does for existing companies; on a fresh database V13 runs
-- before this seed). Unpublished: EntitlementsPublisher sends the first CompanyEntitlementsChanged.
INSERT INTO company_subscriptions (company_id, plan, modules, changed_at, changed_by, published_version, version)
SELECT id, 'MAGAZYN_PRO', CASE WHEN id = '00000000-0000-0000-0000-000000000030' THEN 'MARKET,TRANSPORT,COURIERS' ELSE 'MARKET' END,
       now(), 'seed', 0, 1
FROM companies
WHERE id IN ('00000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000010',
             '00000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000030',
             '00000000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000050',
             '00000000-0000-0000-0000-000000000060')
ON CONFLICT (company_id) DO NOTHING;

-- WS-6: Mega-Trade runs its own fleet in Kraków, so it holds the TRANSPORT module (CARRY is derived from it). On a
-- database seeded earlier the row exists: bump the version so EntitlementsPublisher sends the change (idempotent).
UPDATE company_subscriptions SET modules = 'MARKET,TRANSPORT', changed_at = now(), changed_by = 'seed',
                                 version = version + 1
WHERE company_id = '00000000-0000-0000-0000-000000000030' AND modules NOT LIKE '%TRANSPORT%';

-- WS-7: and the COURIERS module (parcels by InPost / the Fake carrier), same idempotent bump.
UPDATE company_subscriptions SET modules = modules || ',COURIERS', changed_at = now(), changed_by = 'seed',
                                 version = version + 1
WHERE company_id = '00000000-0000-0000-0000-000000000030' AND modules NOT LIKE '%COURIERS%';

-- CANONICAL DEMO IDENTITY (F-41). This seed is the single source of truth for company / user identity; every other
-- service seed copies these values (table in backend/README.md "Canonical demo identity"). Re-applied on databases
-- seeded before the change (idempotent, keyed by id). NIPs pass the Polish NIP checksum (weights 6,5,7,2,3,4,5,6,7);
-- names, addresses and IBANs match users MockRegistry (KYB registry / Biała lista fixtures).
UPDATE companies SET legal_name = 'Nexlify Platform sp. z o.o.', trade_name = 'Nexlify', tax_id = '5252812355',
                     street = 'ul. Wały Chrobrego 1', postal_code = '70-500', city = 'Szczecin',
                     bank_iban = 'PL61109010140000071219812874'
WHERE id = '00000000-0000-0000-0000-000000000001';
UPDATE companies SET legal_name = 'Hurtownia Bałtyk sp. z o.o.', trade_name = 'Hurtownia Bałtyk', tax_id = '5833012343',
                     street = 'ul. Długie Pobrzeże 12', postal_code = '80-888', city = 'Gdańsk',
                     bank_iban = 'PL27114020040000300201355387'
WHERE id = '00000000-0000-0000-0000-000000000010';
UPDATE companies SET legal_name = 'Agro-Pol S.A.', trade_name = 'Agro-Pol', tax_id = '7122903451',
                     street = 'ul. Rolnicza 7', postal_code = '70-001', city = 'Szczecin',
                     bank_iban = 'PL84101010230000261395123456'
WHERE id = '00000000-0000-0000-0000-000000000020';
UPDATE companies SET legal_name = 'Mega-Trade sp. z o.o.', trade_name = 'Mega-Trade', tax_id = '7781405674',
                     street = 'ul. Głogowska 210', postal_code = '60-104', city = 'Poznań',
                     bank_iban = 'PL10105000997603123456789123'
WHERE id = '00000000-0000-0000-0000-000000000030';
-- Every seeded IBAN passes the ISO 13616 mod-97 check (earlier seeds carried invalid check digits).
UPDATE companies SET bank_iban = 'PL34109010140000071219812875' WHERE id = '00000000-0000-0000-0000-000000000040';
UPDATE companies SET bank_iban = 'PL20102055581111123456789012' WHERE id = '00000000-0000-0000-0000-000000000050';
UPDATE companies SET bank_iban = 'PL48105000997603123456780000' WHERE id = '00000000-0000-0000-0000-000000000060';

-- ---------------------------------------------------------------------------------------------- users
INSERT INTO users (id, company_id, email, first_name, last_name, phone_number, account_status, roles, owner, gender,
                   password_hash, is_email_verified, data_processing_consent, created_at)
VALUES
    -- Nexlify Platform (PLATFORM, CARRY)
    ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001', 'admin@nexlify.pl', 'Adam', 'Nowicki', NULL, 'ACTIVE', 'PLATFORM_ADMIN', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '400 days'),
    ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001', 'moderator@nexlify.pl', 'Monika', 'Wrona', NULL, 'ACTIVE', 'PLATFORM_MODERATOR', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '399 days'),
    ('10000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000001', 'verification@nexlify.pl', 'Weronika', 'Kos', NULL, 'ACTIVE', 'VERIFICATION_OFFICER', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '398 days'),
    ('10000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000001', 'catalog@nexlify.pl', 'Cezary', 'Lis', NULL, 'ACTIVE', 'CATALOG_MODERATOR', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '397 days'),
    ('10000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000001', 'planner@nexlify.pl', 'Paweł', 'Kurek', NULL, 'ACTIVE', 'LOGISTICS_PLANNER', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '396 days'),
    ('10000000-0000-0000-0000-000000000006', '00000000-0000-0000-0000-000000000001', 'logistics@nexlify.pl', 'Dorota', 'Sowa', NULL, 'ACTIVE', 'LOGISTICS_OPERATOR', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '395 days'),
    ('10000000-0000-0000-0000-000000000007', '00000000-0000-0000-0000-000000000001', 'hub@nexlify.pl', 'Henryk', 'Bąk', NULL, 'ACTIVE', 'HUB_OPERATOR', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '394 days'),
    ('10000000-0000-0000-0000-000000000008', '00000000-0000-0000-0000-000000000001', 'driver@nexlify.pl', 'Damian', 'Wilk', '+48 600 100 008', 'ACTIVE', 'DRIVER', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '393 days'),
    ('10000000-0000-0000-0000-000000000009', '00000000-0000-0000-0000-000000000001', 'finance@nexlify.pl', 'Filip', 'Zając', NULL, 'ACTIVE', 'FINANCE_OFFICER', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '392 days'),
    -- Hurtownia Bałtyk (BUY)
    ('10000000-0000-0000-0000-000000000011', '00000000-0000-0000-0000-000000000010', 'admin@baltyk.pl', 'Marek', 'Bałtycki', '+48 600 100 011', 'ACTIVE', 'COMPANY_ADMIN', true, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '130 days'),
    ('10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010', 'purchaser@baltyk.pl', 'Joanna', 'Wiśniewska', '+48 600 100 012', 'ACTIVE', 'PURCHASER', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '129 days'),
    ('10000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000010', 'finance@baltyk.pl', 'Ewa', 'Morska', NULL, 'ACTIVE', 'COMPANY_FINANCE', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '128 days'),
    -- Agro-Pol (SELL)
    ('10000000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000020', 'admin@agropol.pl', 'Piotr', 'Rolny', '+48 600 100 021', 'ACTIVE', 'COMPANY_ADMIN', true, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '210 days'),
    ('10000000-0000-0000-0000-000000000022', '00000000-0000-0000-0000-000000000020', 'sales@agropol.pl', 'Anna', 'Zielińska', '+48 600 100 022', 'ACTIVE', 'SALES_MANAGER', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '209 days'),
    ('10000000-0000-0000-0000-000000000023', '00000000-0000-0000-0000-000000000020', 'warehouse@agropol.pl', 'Krzysztof', 'Polak', NULL, 'ACTIVE', 'WAREHOUSE_OPERATOR', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '208 days'),
    ('10000000-0000-0000-0000-000000000024', '00000000-0000-0000-0000-000000000020', 'supervisor@agropol.pl', 'Barbara', 'Nowak', NULL, 'ACTIVE', 'WAREHOUSE_SUPERVISOR,WAREHOUSE_OPERATOR', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '207 days'),
    ('10000000-0000-0000-0000-000000000025', '00000000-0000-0000-0000-000000000020', 'finance@agropol.pl', 'Grzegorz', 'Kwiat', NULL, 'ACTIVE', 'COMPANY_FINANCE', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '206 days'),
    -- Mega-Trade (BUY, SELL)
    ('10000000-0000-0000-0000-000000000031', '00000000-0000-0000-0000-000000000030', 'admin@megatrade.pl', 'Tomasz', 'Megowski', '+48 600 100 031', 'ACTIVE', 'COMPANY_ADMIN', true, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '70 days'),
    ('10000000-0000-0000-0000-000000000032', '00000000-0000-0000-0000-000000000030', 'purchaser@megatrade.pl', 'Katarzyna', 'Duda', NULL, 'ACTIVE', 'PURCHASER', false, 'f', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '69 days'),
    ('10000000-0000-0000-0000-000000000033', '00000000-0000-0000-0000-000000000030', 'sales@megatrade.pl', 'Robert', 'Handel', NULL, 'ACTIVE', 'SALES_MANAGER', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '68 days'),
    ('10000000-0000-0000-0000-000000000034', '00000000-0000-0000-0000-000000000030', 'warehouse@megatrade.pl', 'Łukasz', 'Skład', NULL, 'ACTIVE', 'WAREHOUSE_OPERATOR', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '67 days'),
    -- Mega-Trade fleet in Kraków (WS-6, TRANSPORT module): fleet manager and two account drivers
    ('10000000-0000-0000-0000-000000000035', '00000000-0000-0000-0000-000000000030', 'transport@megatrade.pl', 'Ireneusz', 'Flota', '+48 600 100 035', 'ACTIVE', 'FLEET_MANAGER', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '30 days'),
    ('10000000-0000-0000-0000-000000000036', '00000000-0000-0000-0000-000000000030', 'kierowca1@megatrade.pl', 'Andrzej', 'Furman', '+48 600 100 036', 'ACTIVE', 'FLEET_DRIVER', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '29 days'),
    ('10000000-0000-0000-0000-000000000037', '00000000-0000-0000-0000-000000000030', 'kierowca2@megatrade.pl', 'Bartosz', 'Szlak', '+48 600 100 037', 'ACTIVE', 'FLEET_DRIVER', false, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '29 days'),
    -- Companies waiting for KYB (company admins can log in and see the banner)
    ('10000000-0000-0000-0000-000000000041', '00000000-0000-0000-0000-000000000040', 'admin@braci-nowak.pl', 'Jan', 'Nowak', NULL, 'ACTIVE', 'COMPANY_ADMIN', true, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '2 days'),
    ('10000000-0000-0000-0000-000000000051', '00000000-0000-0000-0000-000000000050', 'admin@pomorzebud.pl', 'Karol', 'Pomorski', NULL, 'ACTIVE', 'COMPANY_ADMIN', true, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '1 day'),
    ('10000000-0000-0000-0000-000000000061', '00000000-0000-0000-0000-000000000060', 'admin@likwidator.pl', 'Zenon', 'Kowal', NULL, 'ACTIVE', 'COMPANY_ADMIN', true, 'm', '$2a$10$Hsbl7xX85tEQDTfVRUcWhOXHH2jvMsRCFe2nE.r2BoIi1mpTI65Q.', true, true, now() - interval '5 hours')
ON CONFLICT DO NOTHING;

-- The demo driver (logistic drivers / trips and orders shipments copy this name).
UPDATE users SET first_name = 'Damian', last_name = 'Wilk', phone_number = '+48 600 100 008'
WHERE id = '10000000-0000-0000-0000-000000000008';

-- Pending invitation (SCR-008 demo): http://localhost:3000/auth/set-password?token=demo-invite-baltyk
INSERT INTO users (id, company_id, email, first_name, last_name, account_status, roles, owner, gender, invite_token,
                   invite_expires_at, invited_by, data_processing_consent, created_at)
VALUES ('10000000-0000-0000-0000-000000000014', '00000000-0000-0000-0000-000000000010', 'nowy.zakupowiec@baltyk.pl',
        'Paweł', 'Nowicki', 'INVITED', 'PURCHASER', false, 'm', 'demo-invite-baltyk', now() + interval '3650 days',
        'Marek Bałtycki', true, now() - interval '1 day')
ON CONFLICT DO NOTHING;

-- -------------------------------------------------------------------------------------- delivery locations
INSERT INTO company_locations (id, company_id, location_name, location_type, street, zip, city, country, contact,
                               receiving_window, lift_required, is_default, latitude, longitude, created_at)
VALUES
    ('20000000-0000-0000-0000-000000000011', '00000000-0000-0000-0000-000000000010', 'Magazyn główny Gdańsk', 'WAREHOUSE',
     'ul. Elbląska 61', '80-718', 'Gdańsk', 'PL', 'Joanna Wiśniewska, +48 600 100 012', 'morning', false, true, 54.3721,
     18.6738, now() - interval '129 days'),
    ('20000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010', 'Oddział Gdynia', 'WAREHOUSE',
     'ul. Hutnicza 40', '81-061', 'Gdynia', 'PL', 'Marek Bałtycki, +48 600 100 011', 'allDay', true, false, 54.5149,
     18.4921, now() - interval '100 days'),
    ('20000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000010', 'Sklep Sopot', 'STORE',
     'ul. Bohaterów Monte Cassino 10', '81-704', 'Sopot', 'PL', 'Ewa Morska', 'afternoon', false, false, NULL, NULL,
     now() - interval '20 days'),
    ('20000000-0000-0000-0000-000000000031', '00000000-0000-0000-0000-000000000030', 'Centrum dystrybucyjne Poznań',
     'WAREHOUSE', 'ul. Głogowska 210', '60-104', 'Poznań', 'PL', 'Katarzyna Duda', 'morning', false, true, 52.3858,
     16.8813, now() - interval '69 days'),
    ('20000000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000020', 'Siedziba Szczecin', 'OFFICE',
     'ul. Rolnicza 7', '70-001', 'Szczecin', 'PL', 'Piotr Rolny', 'allDay', false, true, 53.4285, 14.5528,
     now() - interval '209 days')
ON CONFLICT DO NOTHING;

-- Branches of Hurtownia Bałtyk served by the logistic demo (planning pool, trips TR-0408 / TR-0412): the logistic
-- seed's drop-off addresses and coordinates are exactly these locations.
INSERT INTO company_locations (id, company_id, location_name, location_type, street, zip, city, country, contact,
                               receiving_window, lift_required, is_default, latitude, longitude, created_at)
VALUES
    ('20000000-0000-0000-0000-000000001001', '00000000-0000-0000-0000-000000000010', 'Oddział Warszawa', 'WAREHOUSE',
     'ul. Szyszkowa 35', '02-285', 'Warszawa', 'PL', 'Joanna Wiśniewska, +48 600 100 012', 'afternoon', false, false,
     52.1951, 20.9384, now() - interval '90 days'),
    ('20000000-0000-0000-0000-000000001002', '00000000-0000-0000-0000-000000000010', 'Oddział Łódź', 'WAREHOUSE',
     'ul. Piotrkowska 120', '90-006', 'Łódź', 'PL', 'Joanna Wiśniewska, +48 600 100 012', 'morning', false, false,
     51.7592, 19.4560, now() - interval '90 days'),
    ('20000000-0000-0000-0000-000000001003', '00000000-0000-0000-0000-000000000010', 'Sklep Stargard', 'STORE',
     'ul. Szczecińska 30', '73-110', 'Stargard', 'PL', 'Ewa Morska', 'allDay', false, false, 53.3367, 15.0499,
     now() - interval '60 days'),
    ('20000000-0000-0000-0000-000000001004', '00000000-0000-0000-0000-000000000010', 'Sklep Piaseczno', 'STORE',
     'ul. Puławska 42', '05-500', 'Piaseczno', 'PL', 'Ewa Morska', 'allDay', false, false, 52.0730, 21.0236,
     now() - interval '60 days'),
    ('20000000-0000-0000-0000-000000001005', '00000000-0000-0000-0000-000000000010', 'Sklep Grodzisk Mazowiecki', 'STORE',
     'ul. Sienkiewicza 4', '05-825', 'Grodzisk Mazowiecki', 'PL', 'Ewa Morska', 'allDay', false, false, 52.1094,
     20.6311, now() - interval '60 days'),
    ('20000000-0000-0000-0000-000000001006', '00000000-0000-0000-0000-000000000010', 'Sklep Kutno', 'STORE',
     'ul. Ogrodowa 12', '99-300', 'Kutno', 'PL', 'Ewa Morska', 'allDay', false, false, 52.2306, 19.3641,
     now() - interval '60 days'),
    ('20000000-0000-0000-0000-000000001007', '00000000-0000-0000-0000-000000000010', 'Sklep Pruszków', 'STORE',
     'ul. Kolejowa 5', '05-800', 'Pruszków', 'PL', 'Ewa Morska', 'afternoon', false, false, 52.1706, 20.8119,
     now() - interval '60 days'),
    ('20000000-0000-0000-0000-000000001008', '00000000-0000-0000-0000-000000000010', 'Oddział Katowice', 'WAREHOUSE',
     'ul. Słowackiego 5', '40-094', 'Katowice', 'PL', 'Joanna Wiśniewska, +48 600 100 012', 'morning', false, false,
     50.2649, 19.0238, now() - interval '60 days'),
    -- WS-6: a Bałtyk store in Kraków, inside the 50 km delivery zone of the Mega-Trade fleet (depot KRK, Półłanki 18)
    ('20000000-0000-0000-0000-000000000014', '00000000-0000-0000-0000-000000000010', 'Sklep Kraków', 'STORE',
     'ul. Mogilska 40', '31-546', 'Kraków', 'PL', 'Ewa Morska', 'allDay', false, false, 50.0700, 19.9600,
     now() - interval '10 days')
ON CONFLICT DO NOTHING;

-- ----------------------------------------------------------------------- KYB cases (registry JSON filled at startup)
INSERT INTO verification_cases (id, company_id, type, status, requested_capabilities, submitted_at, sla_due_at,
                                applicant_email, decision_capabilities, decision_tier, decision_reverify_at, decided_at,
                                decided_by)
VALUES
    ('30000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000010', 'INITIAL', 'VERIFIED', 'BUY',
     now() - interval '121 days', now() - interval '120 days', 'admin@baltyk.pl', 'BUY', 'LOW', current_date + 245,
     now() - interval '120 days', '10000000-0000-0000-0000-000000000003'),
    ('30000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000020', 'INITIAL', 'VERIFIED', 'SELL',
     now() - interval '201 days', now() - interval '200 days', 'admin@agropol.pl', 'SELL', 'LOW', current_date + 165,
     now() - interval '200 days', '10000000-0000-0000-0000-000000000003'),
    ('30000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000030', 'INITIAL', 'VERIFIED', 'BUY,SELL',
     now() - interval '61 days', now() - interval '60 days', 'admin@megatrade.pl', 'BUY,SELL', 'MEDIUM',
     current_date + 20, now() - interval '60 days', '10000000-0000-0000-0000-000000000003'),
    ('30000000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000040', 'INITIAL', 'PENDING', 'BUY',
     now() - interval '2 days', now() + interval '20 hours', 'admin@braci-nowak.pl', NULL, NULL, NULL, NULL, NULL),
    ('30000000-0000-0000-0000-000000000050', '00000000-0000-0000-0000-000000000050', 'INITIAL', 'PENDING', 'BUY,SELL',
     now() - interval '1 day', now() + interval '4 hours', 'admin@pomorzebud.pl', NULL, NULL, NULL, NULL, NULL),
    ('30000000-0000-0000-0000-000000000060', '00000000-0000-0000-0000-000000000060', 'INITIAL', 'PENDING', 'BUY',
     now() - interval '5 hours', now() + interval '19 hours', 'admin@likwidator.pl', NULL, NULL, NULL, NULL, NULL)
ON CONFLICT DO NOTHING;

INSERT INTO kyb_events (id, company_id, kind, at, actor, capabilities, open, note)
VALUES
    ('40000000-0000-0000-0000-000000000010', '00000000-0000-0000-0000-000000000010', 'VERIFIED', now() - interval '120 days', 'Weronika Kos', 'BUY', NULL, NULL),
    ('40000000-0000-0000-0000-000000000020', '00000000-0000-0000-0000-000000000020', 'VERIFIED', now() - interval '200 days', 'Weronika Kos', 'SELL', NULL, NULL),
    ('40000000-0000-0000-0000-000000000030', '00000000-0000-0000-0000-000000000030', 'VERIFIED', now() - interval '60 days', 'Weronika Kos', 'BUY,SELL', NULL, 'Tier MEDIUM — rachunek potwierdzony'),
    ('40000000-0000-0000-0000-000000000040', '00000000-0000-0000-0000-000000000040', 'SUBMITTED', now() - interval '2 days', 'Jan Nowak', 'BUY', NULL, NULL),
    ('40000000-0000-0000-0000-000000000050', '00000000-0000-0000-0000-000000000050', 'SUBMITTED', now() - interval '1 day', 'Karol Pomorski', 'BUY,SELL', NULL, NULL),
    ('40000000-0000-0000-0000-000000000060', '00000000-0000-0000-0000-000000000060', 'SUBMITTED', now() - interval '5 hours', 'Zenon Kowal', 'BUY', NULL, NULL)
ON CONFLICT DO NOTHING;

INSERT INTO audit_entries (id, at, actor, role, action, object, correlation_id)
VALUES
    ('50000000-0000-0000-0000-000000000001', now() - interval '120 days', 'Weronika Kos', 'VER', 'kyb.case.approve', 'Hurtownia Bałtyk sp. z o.o.', '7f1c2d3e-0000-4000-8000-000000000001'),
    ('50000000-0000-0000-0000-000000000002', now() - interval '60 days', 'Weronika Kos', 'VER', 'kyb.case.approve', 'Mega-Trade sp. z o.o.', '7f1c2d3e-0000-4000-8000-000000000002'),
    ('50000000-0000-0000-0000-000000000003', now() - interval '3 days', 'Adam Nowicki', 'ADM', 'platform.staff.roles', 'catalog@nexlify.pl', '7f1c2d3e-0000-4000-8000-000000000003'),
    ('50000000-0000-0000-0000-000000000004', now() - interval '2 days', 'system', NULL, 'kyb.case.submit', 'Hurtownia Bracia Nowak sp. j.', '7f1c2d3e-0000-4000-8000-000000000004')
ON CONFLICT DO NOTHING;
