import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, pageContent } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';

import { claimsFixtures, ordersFixtures } from './fixtures';
import type { CreateOrderPayload, Order, OrderStatus, RmaClaim } from './types';

// eslint-disable-next-line @typescript-eslint/no-explicit-any
function normalizeOrder(item: any): Order {
    return {
        id: item.id,
        orderNumber: item.orderNumber ?? item.id,
        customerName: item.customerName ?? item.buyerName ?? '',
        status: item.status ?? 'SUBMITTED',
        totalAmount: Number(item.totalAmount ?? item.totalPrice ?? 0),
        currency: item.currency ?? 'PLN',
        itemsCount: item.items?.length ?? 0,
        deliveryCity: item.deliveryCity ?? '',
        createdAt: item.createdAt ?? '',
        items: item.items ?? [],
    };
}

export function useOrdersQuery() {
    const tenant = useTenantId();
    return useQuery<Order[]>({
        queryKey: queryKeys.orders.all(tenant),
        queryFn: async () => {
            if (fixturesEnabled()) return fixtureResponse(() => ordersFixtures.all());
            return pageContent(await http<{ content?: unknown[] } | unknown[]>('/api/v1/orders')).map(normalizeOrder);
        },
        staleTime: 30 * 1000,
    });
}

export type CreateOrderInput = Partial<Order> & { deliveryAddress?: string; notes?: string; requestedDeliveryDate?: string };

export function useCreateOrderMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (newOrder: CreateOrderInput): Promise<Order> => {
            const payload: CreateOrderPayload = {
                deliveryAddress: newOrder.deliveryAddress ?? '',
                deliveryCity: newOrder.deliveryCity ?? '',
                currency: newOrder.currency ?? 'PLN',
                notes: newOrder.notes,
                requestedDeliveryDate: newOrder.requestedDeliveryDate,
                items: (newOrder.items ?? []).map((it) => ({
                    sku: it.sku,
                    productName: it.name,
                    quantity: it.quantity,
                    unitPrice: it.unitPrice,
                })),
            };
            if (!fixturesEnabled()) {
                const created = await http<Record<string, unknown>>('/api/v1/orders', { method: 'POST', body: payload });
                return normalizeOrder({ ...newOrder, ...created });
            }
            const order: Order = {
                id: newOrder.id ?? fixtureId('ord'),
                orderNumber: newOrder.orderNumber ?? `ZAM/2026/11/${String(Math.floor(1000 + Math.random() * 9000))}`,
                customerName: newOrder.customerName ?? '',
                status: (newOrder.status as OrderStatus) ?? 'SUBMITTED',
                totalAmount: newOrder.totalAmount ?? 0,
                currency: newOrder.currency ?? 'PLN',
                itemsCount: newOrder.items?.length ?? 0,
                deliveryCity: newOrder.deliveryCity ?? '',
                createdAt: new Date().toISOString(),
                items: newOrder.items ?? [],
            };
            return fixtureResponse(() => ordersFixtures.upsert(order, (o) => o.id));
        },
        onSuccess: async () => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.orders.all(tenant) });
            toast.success('Черновик заказа создан');
        },
    });
}

export function useUpdateOrderStatusMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        // TODO(api): no generic status endpoint; real transitions are submit/cancel/ready-for-pickup per state machine.
        mutationFn: async ({ orderId, nextStatus }: { orderId: string; nextStatus: OrderStatus }) =>
            fixtureResponse(() => {
                ordersFixtures.update((o) => o.id === orderId, (o) => ({ ...o, status: nextStatus }));
                return { orderId, nextStatus };
            }),
        onSuccess: async ({ nextStatus }) => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.orders.all(tenant) });
            toast.info(`Статус заказа обновлен: ${nextStatus}`);
        },
    });
}

// ---------- Claims / disputes ----------
// TODO(api): disputes endpoints (orders service) are not implemented yet — fixtures only.

export function useClaimsQuery() {
    const tenant = useTenantId();
    return useQuery<RmaClaim[]>({
        queryKey: queryKeys.claims.all(tenant),
        queryFn: () => fixtureResponse(() => claimsFixtures.all()),
        staleTime: 60 * 1000,
    });
}

export function useCreateClaimMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async (newClaim: Partial<RmaClaim>) =>
            fixtureResponse(() => {
                const claim: RmaClaim = {
                    id: newClaim.id ?? fixtureId('rma'),
                    claimNumber: newClaim.claimNumber ?? `RMA-2026-${Math.floor(100 + Math.random() * 900)}`,
                    orderNumber: newClaim.orderNumber ?? '',
                    supplierName: newClaim.supplierName ?? '',
                    reason: newClaim.reason ?? '',
                    claimAmountPln: newClaim.claimAmountPln ?? 0,
                    reportedDate: newClaim.reportedDate ?? new Date().toISOString().split('T')[0]!,
                    status: 'PENDING_SUPPLIER',
                    settlementType: newClaim.settlementType ?? 'Investigation in progress',
                };
                claimsFixtures.upsert(claim, (c) => c.id);
                ordersFixtures.update(
                    (o) => o.orderNumber === claim.orderNumber || o.id === claim.orderNumber,
                    (o) => ({ ...o, status: 'DISPUTED' as OrderStatus }),
                );
                return claim;
            }),
        onSuccess: async (claim) => {
            await Promise.all([
                queryClient.invalidateQueries({ queryKey: queryKeys.claims.all(tenant) }),
                queryClient.invalidateQueries({ queryKey: queryKeys.orders.all(tenant) }),
            ]);
            toast.success(`Претензия ${claim.claimNumber} зарегистрирована! Заказ переведен в статус DISPUTED.`);
        },
    });
}

export function useResolveClaimMutation() {
    const queryClient = useQueryClient();
    const tenant = useTenantId();

    return useMutation({
        mutationFn: async ({ claimId, decision }: { claimId: string; decision: 'APPROVED' | 'REJECTED' }) =>
            fixtureResponse(() => {
                claimsFixtures.update(
                    (c) => c.id === claimId,
                    (c) => ({
                        ...c,
                        status: decision === 'APPROVED' ? 'APPROVED_CREDIT_NOTE' : 'REPLACEMENT_DISPATCHED',
                        settlementType:
                            decision === 'APPROVED' ? 'Faktura Korygująca issued' : 'Rejected / Closed without settlement',
                    }),
                );
                return { claimId, decision };
            }),
        onSuccess: async () => {
            await queryClient.invalidateQueries({ queryKey: queryKeys.claims.all(tenant) });
            toast.success('Решение арбитража зарегистрировано!');
        },
    });
}
