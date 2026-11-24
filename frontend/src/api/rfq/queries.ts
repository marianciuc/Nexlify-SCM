import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, pageContent } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import useEnvironmentStore from '@/service/env/environment-store';

import { rfqFixtures } from './fixtures';
import type { CreateRfqPayload, RfqItem, SubmitBidPayload } from './types';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
export function normalizeRfqRecord(item: any): RfqItem {
    return {
        id: item.id,
        rfqNumber: item.rfqNumber || item.id,
        title: item.title,
        category: item.category || '',
        description: item.description || '',
        issuerName: item.issuerName || '',
        deliveryLocation: [item.deliveryAddress, item.deliveryCity].filter(Boolean).join(', '),
        deadline: item.deadline || '',
        targetBudget: Number(item.budgetAmount || 0),
        currency: item.currency || 'PLN',
        status: item.status || 'OPEN',
        requiredQuantity: (item.items || []).reduce((sum: number, line: any) => sum + Number(line.quantity || 0), 0),
        unitOfMeasure: item.items?.[0]?.unitOfMeasure || '',
        createdAt: item.createdAt || '',
        items: (item.items || []).map((line: any) => ({
            id: line.id,
            sku: line.sku || '',
            name: line.productName || line.name || '',
            quantity: Number(line.quantity || 0),
            unit: line.unitOfMeasure || 'pcs',
            description: line.description || '',
            allowSubstitute: Boolean(line.allowAlternatives),
        })),
        bids: (item.bids || []).map((bid: any) => ({
            id: bid.id,
            rfqId: bid.rfqId || item.id,
            supplierId: bid.supplierCompanyId,
            supplierName: bid.supplierName || '',
            supplierNip: bid.supplierNip || '',
            bidAmount: Number(bid.totalPrice || 0),
            currency: bid.currency || item.currency || 'PLN',
            leadTimeDays: Number(bid.items?.[0]?.leadTimeDays || 0),
            warrantyTerms: bid.paymentTerms || '',
            status: bid.status || 'PENDING',
            notes: bid.notes || '',
            submittedAt: bid.submittedAt || '',
            items: (bid.items || []).map((line: any) => ({
                id: line.id,
                rfqItemId: line.rfqItemId,
                offeredSku: line.offeredSku || '',
                productName: line.productName || '',
                quantity: Number(line.quantity || 0),
                unitPrice: Number(line.unitPrice || 0),
                isAlternative: Boolean(line.isAlternative),
                alternativeReason: line.alternativeReason || '',
                leadTimeDays: Number(line.leadTimeDays || 0),
            })),
        })),
    };
}

export function useRfqsQuery() {
    const tenant = useTenantId();
    return useQuery<RfqItem[]>({
        queryKey: queryKeys.rfq.all(tenant),
        queryFn: async () => {
            if (fixturesEnabled()) return fixtureResponse(() => rfqFixtures.all());
            return pageContent(await http<{ content?: unknown[] } | unknown[]>('/api/v1/rfq', { query: { page: 0, size: 20 } })).map(normalizeRfqRecord);
        },
        staleTime: 30 * 1000,
    });
}

export function useRfqDetailQuery(rfqId: string) {
    const tenant = useTenantId();
    return useQuery<RfqItem | null>({
        queryKey: queryKeys.rfq.detail(tenant, rfqId),
        enabled: Boolean(rfqId),
        queryFn: async () => {
            if (fixturesEnabled()) return fixtureResponse(() => rfqFixtures.find((rfq) => rfq.id === rfqId) ?? null);
            return normalizeRfqRecord(await http(`/api/v1/rfq/${encodeURIComponent(rfqId)}`));
        },
        staleTime: 30 * 1000,
    });
}

export function useOpenRfqsQuery() {
    const tenant = useTenantId();
    return useQuery<RfqItem[]>({
        queryKey: queryKeys.rfq.openBoard(tenant),
        queryFn: async () => {
            if (fixturesEnabled()) return fixtureResponse(() => rfqFixtures.all().filter((rfq) => rfq.status === 'OPEN'));
            return pageContent(
                await http<{ content?: unknown[] } | unknown[]>('/api/v1/rfq/board/open', { query: { page: 0, size: 20 } }),
            ).map(normalizeRfqRecord);
        },
        staleTime: 30 * 1000,
    });
}

function rfqFromPayload(payload: CreateRfqPayload, issuerName: string, status: RfqItem['status']): RfqItem {
    return {
        id: fixtureId('rfq'),
        rfqNumber: `RFQ-2026-${Math.floor(1000 + Math.random() * 9000)}`,
        title: payload.title,
        category: payload.category ?? '',
        description: payload.description ?? '',
        issuerName,
        deliveryLocation: [payload.deliveryAddress, payload.deliveryCity].filter(Boolean).join(', '),
        deadline: payload.deadline,
        targetBudget: Number(payload.budgetAmount ?? 0),
        currency: payload.currency ?? 'PLN',
        status,
        requiredQuantity: payload.items.reduce((sum, line) => sum + line.quantity, 0),
        unitOfMeasure: payload.items[0]?.unitOfMeasure ?? '',
        createdAt: new Date().toISOString(),
        items: payload.items.map((line, index) => ({
            id: `line-${index}`,
            sku: line.sku ?? '',
            name: line.productName,
            quantity: line.quantity,
            unit: line.unitOfMeasure ?? 'pcs',
            description: line.description ?? '',
            allowSubstitute: Boolean(line.allowAlternatives),
        })),
        bids: [],
    };
}

export function useCreateRfqMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (payload: CreateRfqPayload): Promise<{ rfq: RfqItem; published: boolean }> => {
            const issuerName = useEnvironmentStore.getState().currentTenant?.name ?? '';
            if (fixturesEnabled()) {
                return fixtureResponse(() => ({
                    rfq: rfqFixtures.upsert(rfqFromPayload(payload, issuerName, 'OPEN'), (r) => r.id),
                    published: true,
                }));
            }
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
            const created = await http<any>('/api/v1/rfq', { method: 'POST', body: payload });
            // eslint-disable-next-line @typescript-eslint/no-explicit-any
            let published: any = null;
            try {
                published = await http(`/api/v1/rfq/${encodeURIComponent(created.id)}/publish`, { method: 'POST' });
            } catch {
                // The RFQ exists as a draft; that state is reported truthfully below and stays recoverable.
            }
            const rfq = normalizeRfqRecord({ ...created, ...(published ?? {}), status: published ? 'OPEN' : 'DRAFT' });
            return { rfq, published: Boolean(published) };
        },
        onSuccess: async ({ rfq, published }) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.rfq.all(tenant) });
            if (published) toast.success(`Тендер ${rfq.rfqNumber || rfq.title} опубликован`);
            else toast.warning(`Тендер ${rfq.rfqNumber || rfq.title} сохранён как черновик: публикация не завершилась. Его можно опубликовать из реестра.`);
        },
    });
}

export function useAwardBidMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async ({ rfqId, bidId }: { rfqId: string; bidId: string }) => {
            if (!fixturesEnabled()) {
                return http(`/api/v1/rfq/${encodeURIComponent(rfqId)}/award/${encodeURIComponent(bidId)}`, { method: 'POST' });
            }
            return fixtureResponse(() =>
                rfqFixtures.update(
                    (rfq) => rfq.id === rfqId,
                    (rfq) => ({
                        ...rfq,
                        status: 'AWARDED',
                        bids: rfq.bids.map((bid) => ({ ...bid, status: bid.id === bidId ? 'ACCEPTED' : 'REJECTED' })),
                    }),
                ),
            );
        },
        onSuccess: async () => {
            // Prefix invalidation covers the list, the open board and the detail.
            await queryClient.invalidateQueries({ queryKey: queryKeys.rfq.all(tenant) });
            toast.success('Предложение выбрано. Статус тендера обновлён.');
        },
    });
}

export function useSubmitBidMutation(rfqId: string) {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (payload: SubmitBidPayload) => {
            if (!fixturesEnabled()) {
                return http(`/api/v1/rfq/${encodeURIComponent(rfqId)}/bids`, { method: 'POST', body: payload });
            }
            const supplierName = useEnvironmentStore.getState().currentTenant?.name ?? '';
            return fixtureResponse(() =>
                rfqFixtures.update(
                    (rfq) => rfq.id === rfqId,
                    (rfq) => ({
                        ...rfq,
                        bids: [
                            ...rfq.bids,
                            {
                                id: fixtureId('bid'),
                                rfqId,
                                supplierName,
                                supplierNip: '',
                                bidAmount: payload.totalPrice,
                                currency: payload.currency ?? rfq.currency,
                                leadTimeDays: payload.items[0]?.leadTimeDays ?? 0,
                                warrantyTerms: payload.paymentTerms ?? '',
                                status: 'PENDING',
                                notes: payload.notes ?? '',
                                submittedAt: new Date().toISOString(),
                            },
                        ],
                    }),
                ),
            );
        },
        onSuccess: async () => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.rfq.all(tenant) });
        },
    });
}
