-- Dev-only demo data (profile `local`): a few notifications per demo user so the notification centre is not empty.
-- Recipients = users seed ids (10000000-…-0000000000NN, backend/README.md "Demo logins"); titles, messages, hrefs,
-- sources and templates follow NotificationRouter, references point at the orders / billing / logistic seeds.
-- Repeatable + idempotent (ON CONFLICT (id) DO NOTHING); source_event_id stays NULL (no Kafka event behind a seed row).
INSERT INTO notifications (id, recipient_user_id, recipient_company_id, type, category, title, message, reference_id,
                           href, source, template, read_at, created_at) VALUES
    -- purchaser@baltyk.pl (Joanna Wiśniewska, Hurtownia Bałtyk)
    ('c0000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010',
     'LOGISTICS', 'orders', 'Przesyłka w drodze: ZAM/2026/11/0003', 'Kierowca odebrał towar od sprzedawcy.',
     'ZAM/2026/11/0003', '/buyer/orders', 'Zakupy', 'shipment-picked-up', NULL, now() - interval '1 days'),
    ('c0000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010',
     'LOGISTICS', 'orders', 'Przesyłka doręczona: ZAM/2026/11/0002', 'Potwierdź odbiór lub zgłoś spór w ciągu 72 godz.',
     'ZAM/2026/11/0002', '/buyer/orders', 'Zakupy', 'shipment-delivered', NULL, now() - interval '4 days'),
    ('c0000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010',
     'PAYMENT', 'invoices', 'Płatność nieudana: ZAM/2026/11/0006', 'Spróbuj ponownie lub zapłać przelewem.',
     'ZAM/2026/11/0006', '/buyer/invoices', 'Faktury', 'payment-problem', NULL,
     now() - interval '1 days' + interval '5 hours'),
    ('c0000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010',
     'ORDER', 'orders', 'Zamówienie ZAM/2026/11/0004 — w realizacji', 'Status zamówienia: w realizacji.',
     'ZAM/2026/11/0004', '/buyer/orders', 'Zakupy', 'order-status', now() - interval '2 days',
     now() - interval '3 days' + interval '8 hours'),
    ('c0000000-0000-0000-0000-000000000005', '10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010',
     'ORDER', 'orders', 'Zamówienie ZAM/2026/11/0007 anulowane', 'Zamówienie zostało anulowane.',
     'ZAM/2026/11/0007', '/buyer/orders', 'Zakupy', 'order-cancelled', now() - interval '7 days',
     now() - interval '8 days' + interval '12 hours'),
    ('c0000000-0000-0000-0000-000000000006', '10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010',
     'ORDER', 'orders', 'Zamówienie ZAM/2026/11/0001 — zakończone', 'Status zamówienia: zakończone.',
     'ZAM/2026/11/0001', '/buyer/orders', 'Zakupy', 'order-status', now() - interval '6 days', now() - interval '7 days'),
    -- finance@baltyk.pl (Hurtownia Bałtyk)
    ('c0000000-0000-0000-0000-000000000011', '10000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000010',
     'PAYMENT', 'invoices', 'Nowa faktura FV/AGR/2026/11/0005', 'Wystawiono fakturę za towar. Sprawdź termin płatności.',
     'FV/AGR/2026/11/0005', '/buyer/invoices', 'Faktury', 'invoice-issued', NULL,
     now() - interval '1 days' + interval '4 hours'),
    ('c0000000-0000-0000-0000-000000000012', '10000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000010',
     'PAYMENT', 'invoices', 'Płatność przyjęta: ZAM/2026/11/0004',
     'Dziękujemy, płatność za fakturę FV/MGT/2026/11/0004 została zaksięgowana.',
     'ZAM/2026/11/0004', '/buyer/invoices', 'Faktury', 'payment-received', now() - interval '2 days',
     now() - interval '3 days' + interval '6 hours'),
    -- sales@agropol.pl / warehouse@agropol.pl / finance@agropol.pl (Agro-Pol)
    ('c0000000-0000-0000-0000-000000000021', '10000000-0000-0000-0000-000000000022', '00000000-0000-0000-0000-000000000020',
     'ORDER', 'orders', 'Nowe zamówienie ZAM/2026/11/0005',
     'Kupujący złożył zamówienie. Sprawdź pozycje i przygotuj realizację.',
     'ZAM/2026/11/0005', '/supplier/orders', 'Sprzedaż', 'order-new-seller', NULL, now() - interval '1 days'),
    ('c0000000-0000-0000-0000-000000000022', '10000000-0000-0000-0000-000000000023', '00000000-0000-0000-0000-000000000020',
     'ORDER', 'orders', 'Nowe zamówienie ZAM/2026/11/0011',
     'Kupujący złożył zamówienie. Sprawdź pozycje i przygotuj realizację.',
     'ZAM/2026/11/0011', '/supplier/orders', 'Sprzedaż', 'order-new-seller', NULL, now() - interval '5 hours'),
    ('c0000000-0000-0000-0000-000000000023', '10000000-0000-0000-0000-000000000023', '00000000-0000-0000-0000-000000000020',
     'LOGISTICS', 'orders', 'Nowe sloty załadunku', 'Potwierdź sloty przy rampie do 18:00.',
     'TR-0412', '/supplier/loading', 'Magazyn', 'dock-slot', now() - interval '12 hours', now() - interval '18 hours'),
    ('c0000000-0000-0000-0000-000000000024', '10000000-0000-0000-0000-000000000025', '00000000-0000-0000-0000-000000000020',
     'PAYMENT', 'invoices', 'Wpłata zaksięgowana: ZAM/2026/11/0011', 'Kupujący opłacił fakturę FV/2026/11/01101.',
     'ZAM/2026/11/0011', '/supplier/finance', 'Finanse', 'payment-received', NULL, now() - interval '3 hours'),
    -- sales@megatrade.pl (Mega-Trade)
    ('c0000000-0000-0000-0000-000000000031', '10000000-0000-0000-0000-000000000033', '00000000-0000-0000-0000-000000000030',
     'ALERT', 'risk', 'Spór do zamówienia ZAM/2026/11/0008',
     'Kupujący zgłosił reklamację. Odpowiedz w panelu zamówienia.',
     'ZAM/2026/11/0008', '/supplier/orders', 'Sprzedaż', 'dispute-opened', NULL, now() - interval '5 days'),
    -- planner@nexlify.pl (Nexlify Platform)
    ('c0000000-0000-0000-0000-000000000041', '10000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000001',
     'LOGISTICS', 'orders', 'Plan tras gotowy (przebieg 1187)', 'Kursy: 1.',
     '1187', '/logistics/planner', 'Logistyka', 'planning-ready', now() - interval '7 days',
     now() - interval '7 days' + interval '1 hours')
ON CONFLICT (id) DO NOTHING;

-- Recipient directory of the seeded users (users seed = single source of truth, backend/README.md "Demo logins").
-- Without it a demo user becomes a recipient only after their first call to the notification API (touch) or a
-- user-event, so an event for a company whose matching role was never seen fell back to "all known users" (e.g. an
-- RFQ notice for Mega-Trade's sales landed at its warehouse operator). ON CONFLICT DO NOTHING: rows already learnt
-- from user-events / touches win.
INSERT INTO recipients (user_id, company_id, email, roles, locale, active) VALUES
    ('10000000-0000-0000-0000-000000000001', '00000000-0000-0000-0000-000000000001', 'admin@nexlify.pl', 'PLATFORM_ADMIN', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000002', '00000000-0000-0000-0000-000000000001', 'moderator@nexlify.pl', 'PLATFORM_MODERATOR', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000001', 'verification@nexlify.pl', 'VERIFICATION_OFFICER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000004', '00000000-0000-0000-0000-000000000001', 'catalog@nexlify.pl', 'CATALOG_MODERATOR', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000005', '00000000-0000-0000-0000-000000000001', 'planner@nexlify.pl', 'LOGISTICS_PLANNER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000006', '00000000-0000-0000-0000-000000000001', 'logistics@nexlify.pl', 'LOGISTICS_OPERATOR', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000007', '00000000-0000-0000-0000-000000000001', 'hub@nexlify.pl', 'HUB_OPERATOR', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000008', '00000000-0000-0000-0000-000000000001', 'driver@nexlify.pl', 'DRIVER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000009', '00000000-0000-0000-0000-000000000001', 'finance@nexlify.pl', 'FINANCE_OFFICER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000011', '00000000-0000-0000-0000-000000000010', 'admin@baltyk.pl', 'COMPANY_ADMIN', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000012', '00000000-0000-0000-0000-000000000010', 'purchaser@baltyk.pl', 'PURCHASER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000013', '00000000-0000-0000-0000-000000000010', 'finance@baltyk.pl', 'COMPANY_FINANCE', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000021', '00000000-0000-0000-0000-000000000020', 'admin@agropol.pl', 'COMPANY_ADMIN', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000022', '00000000-0000-0000-0000-000000000020', 'sales@agropol.pl', 'SALES_MANAGER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000023', '00000000-0000-0000-0000-000000000020', 'warehouse@agropol.pl', 'WAREHOUSE_OPERATOR', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000024', '00000000-0000-0000-0000-000000000020', 'supervisor@agropol.pl', 'WAREHOUSE_OPERATOR,WAREHOUSE_SUPERVISOR', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000025', '00000000-0000-0000-0000-000000000020', 'finance@agropol.pl', 'COMPANY_FINANCE', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000031', '00000000-0000-0000-0000-000000000030', 'admin@megatrade.pl', 'COMPANY_ADMIN', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000032', '00000000-0000-0000-0000-000000000030', 'purchaser@megatrade.pl', 'PURCHASER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000033', '00000000-0000-0000-0000-000000000030', 'sales@megatrade.pl', 'SALES_MANAGER', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000034', '00000000-0000-0000-0000-000000000030', 'warehouse@megatrade.pl', 'WAREHOUSE_OPERATOR', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000041', '00000000-0000-0000-0000-000000000040', 'admin@braci-nowak.pl', 'COMPANY_ADMIN', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000051', '00000000-0000-0000-0000-000000000050', 'admin@pomorzebud.pl', 'COMPANY_ADMIN', 'pl', TRUE),
    ('10000000-0000-0000-0000-000000000061', '00000000-0000-0000-0000-000000000060', 'admin@likwidator.pl', 'COMPANY_ADMIN', 'pl', TRUE)
ON CONFLICT (user_id) DO NOTHING;
