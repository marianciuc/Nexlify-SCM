import { createFixtureCollection } from '@/api/fixture-store';

import type { Invoice } from './types';

// TODO(api): legacy demo invoices.
export const INITIAL_INVOICES: Invoice[] = [
    {
        id: '1',
        invoiceNumber: 'FV/2026/09/0042',
        orderNumber: 'ORD-2026-0893',
        buyerName: 'Pomerania Foods Sp. k.',
        buyerNip: '5832918471',
        netAmount: 67300.0,
        vatAmount: 15479.0,
        grossAmount: 82779.0,
        currency: 'PLN',
        issueDate: '2026-09-21',
        dueDate: '2026-10-21',
        paymentStatus: 'PAID',
        paymentMethod: 'SPLIT_PAYMENT',
    },
    {
        id: '2',
        invoiceNumber: 'FV/2026/09/0043',
        orderNumber: 'ORD-2026-0891',
        buyerName: 'Baltic Retail Group Sp. z o.o.',
        buyerNip: '8522619472',
        netAmount: 28450.0,
        vatAmount: 6543.5,
        grossAmount: 34993.5,
        currency: 'PLN',
        issueDate: '2026-09-23',
        dueDate: '2026-10-23',
        paymentStatus: 'UNPAID',
        paymentMethod: 'NET_30',
    },
];

export const invoicesFixtures = createFixtureCollection<Invoice>(() => INITIAL_INVOICES);
