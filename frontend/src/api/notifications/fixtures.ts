import { createFixtureCollection } from '@/api/fixture-store';

import type { AppNotification } from './types';

// Figma demo story (80-Design): Hurtownia Bracia Nowak ↔ ChemPol S.A., order ZAM/2026/11/0142.
export const INITIAL_NOTIFICATIONS: AppNotification[] = [
    {
        id: 'ntf-0142-paid',
        title: 'Płatność zaksięgowana',
        message: 'Zamówienie ZAM/2026/11/0142 zostało opłacone.',
        type: 'PAYMENT',
        timestamp: '2026-11-24T09:12:00Z',
        read: false,
        referenceId: 'ZAM/2026/11/0142',
    },
    {
        id: 'ntf-0087-planned',
        title: 'Przesyłka zaplanowana',
        message: 'DST/2026/11/0087 przydzielono do kursu TR-0412.',
        type: 'LOGISTICS',
        timestamp: '2026-11-24T07:40:00Z',
        read: true,
        referenceId: 'DST/2026/11/0087',
    },
];

export const notificationsFixtures = createFixtureCollection<AppNotification>(() => INITIAL_NOTIFICATIONS);
