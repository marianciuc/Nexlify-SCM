import { createFixtureCollection } from '@/api/fixture-store';

import type { AppNotification } from './types';

const ago = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString();

// Figma demo story (SCR-014 / DRW-001): Hurtownia Bracia Nowak ↔ ChemPol S.A., order ZAM/2026/11/0142.
export const INITIAL_NOTIFICATIONS = (): AppNotification[] => [
    {
        id: 'ntf-0142-delivered',
        title: 'Zamówienie ZAM/2026/11/0142 doręczone — potwierdź odbiór',
        message: 'Potwierdź odbiór lub zgłoś spór w ciągu 72 godz.',
        type: 'ORDER',
        timestamp: ago(2),
        read: false,
        referenceId: 'ZAM/2026/11/0142',
        source: 'Zakupy',
        href: '/buyer/orders',
    },
    {
        id: 'ntf-fv-00981-overdue',
        title: 'Faktura FV/2026/10/00981 jest po terminie (2 214,00 zł)',
        message: 'Spróbuj ponownie lub zapłać przelewem.',
        type: 'PAYMENT',
        timestamp: ago(60),
        read: false,
        referenceId: 'FV/2026/10/00981',
        source: 'Faktury',
        href: '/buyer/invoices',
    },
    {
        id: 'ntf-zo-0018-bids',
        title: '3 oferty w zapytaniu ZO/2026/11/0018 — czas na przydział',
        message: 'Ceny zobaczysz po terminie.',
        type: 'RFQ',
        timestamp: ago(180),
        read: false,
        referenceId: 'ZO/2026/11/0018',
        source: 'Przetargi',
        href: '/buyer/requests',
    },
    {
        id: 'ntf-kyb-due',
        title: 'Weryfikacja firmy wygasa za 7 dni',
        message: 'Do 29.11.2026 zaktualizuj dokumenty.',
        type: 'ALERT',
        timestamp: ago(26 * 60),
        read: true,
        source: 'Firma',
        href: '/company',
    },
    {
        id: 'ntf-0142-paid',
        title: 'Płatność 14 243,40 zł za ZAM/2026/11/0142 zaksięgowana',
        message: 'ZAM/2026/11/0142 opłacone. Sprzedawca przygotowuje towar.',
        type: 'PAYMENT',
        timestamp: ago(9 * 24 * 60),
        read: true,
        referenceId: 'ZAM/2026/11/0142',
        source: 'Faktury',
        href: '/buyer/invoices',
    },
];

export const notificationsFixtures = createFixtureCollection<AppNotification>(INITIAL_NOTIFICATIONS);
