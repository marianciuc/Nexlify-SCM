import { useQuery } from '@tanstack/react-query';

import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, pageContent } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { invoicesFixtures } from './fixtures';
import type { Invoice } from './types';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
function normalizeInvoice(item: any): Invoice {
    const status = item.paymentStatus || item.status;
    return {
        id: item.id,
        invoiceNumber: item.invoiceNumber || '',
        orderNumber: item.orderNumber || item.orderId || '',
        buyerName: item.buyerName || '',
        buyerNip: item.buyerNip || '',
        netAmount: Number(item.netAmount ?? 0),
        vatAmount: Number(item.vatAmount ?? 0),
        grossAmount: Number(item.grossAmount ?? 0),
        currency: item.currency || 'PLN',
        issueDate: item.issueDate || '',
        dueDate: item.dueDate || '',
        paymentStatus: ['PAID', 'UNPAID', 'OVERDUE'].includes(status) ? status : 'UNKNOWN',
        paymentMethod: ['SPLIT_PAYMENT', 'NET_30', 'STRIPE'].includes(item.paymentMethod) ? item.paymentMethod : 'NET_30',
    };
}

export function useInvoicesQuery() {
    const tenant = useTenantId();
    return useQuery<Invoice[]>({
        queryKey: queryKeys.billing.invoices(tenant),
        queryFn: async () => {
            if (fixturesEnabled()) return fixtureResponse(() => invoicesFixtures.all());
            return pageContent(await http<{ content?: unknown[] } | unknown[]>('/api/v1/billing/invoices')).map(normalizeInvoice);
        },
        staleTime: 30 * 1000,
    });
}
