import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { isScenario } from '@/api/fixture-scenario';
import { fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import type { OrderStatus } from '@/types/scm-domain';

import { allSalesOrders, patchSalesState, toSalesOrder, updateSalesOrder } from './sales-fixtures';
import type { DisputePosition, SalesOrder, SellerCancelReason } from './sales-types';

/** Keys live under the purchase-order prefix, so buyer mutations refresh the seller view and vice versa. */
const salesKeys = {
  list: (tenant: string | undefined) => [...queryKeys.purchasing.orders(tenant), 'seller'] as const,
  detail: (tenant: string | undefined, id: string) => [...queryKeys.purchasing.orders(tenant), 'seller', id] as const,
};

/** SCR-213 Zamówienia sprzedaży (and SCR-201 / SCR-222 aggregates). `?scenario=empty` → E1. */
export function useSalesOrdersQuery() {
  const tenant = useTenantId();
  return useQuery<SalesOrder[]>({
    queryKey: salesKeys.list(tenant),
    queryFn: async () => {
      // TODO(api): GET /api/v1/orders?role=seller (seller projection with buyer, batches and profit).
      if (!fixturesEnabled()) return http<SalesOrder[]>('/api/v1/orders', { query: { role: 'seller' } });
      return fixtureResponse(() => (isScenario('empty') ? [] : allSalesOrders()));
    },
  });
}

/**
 * SCR-214 / SCR-223. Scenarios for the Figma S frames: `reserved` (S1), `paid` (S2), `disputed` (S3).
 */
export function useSalesOrderQuery(orderId: string) {
  const tenant = useTenantId();
  return useQuery<SalesOrder>({
    queryKey: salesKeys.detail(tenant, orderId),
    enabled: Boolean(orderId),
    queryFn: async () => {
      // TODO(api): GET /api/v1/orders/{id}?role=seller
      if (!fixturesEnabled()) return http<SalesOrder>(`/api/v1/orders/${encodeURIComponent(orderId)}`, { query: { role: 'seller' } });
      return fixtureResponse(() => {
        const order = allSalesOrders().find((o) => o.id === orderId);
        if (!order) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: orderId });
        if (isScenario('reserved')) return { ...order, status: 'RESERVED' as OrderStatus, stage: 'new' as const };
        if (isScenario('paid')) return { ...order, status: 'PAID' as OrderStatus, stage: 'toPick' as const };
        if (isScenario('disputed') && !order.dispute) {
          return toSalesOrder({ ...order, status: 'DISPUTED', dispute: { number: 'SPR/2026/11/0007', status: 'OPEN', reason: 'damage' } });
        }
        return order;
      });
    },
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

function useSalesMutation<TInput extends { orderId: string }>(run: (input: TInput) => void, real: (input: TInput) => Promise<unknown>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (input: TInput) => {
      if (!fixturesEnabled()) return real(input);
      return fixtureResponse(() => run(input));
    },
    // Shared root: the buyer persona (another tenant) sees the same orders (SCR-108 after a seller cancel).
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.root }),
  });
}

/** Statuses a seller may cancel from (before the driver's pick-up, DLG-208). */
export const SELLER_CANCELLABLE: OrderStatus[] = ['SUBMITTED', 'RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'PAID', 'IN_PROCESSING'];

/** DLG-208 Anuluj zamówienie (sprzedawca): 409 ORDER_INVALID_TRANSITION after pick-up. */
export function useSellerCancelOrderMutation() {
  return useSalesMutation<{ orderId: string; reason: SellerCancelReason; message: string }>(
    ({ orderId, reason, message }) => {
      const order = allSalesOrders().find((o) => o.id === orderId);
      if (!order) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: orderId });
      if (!SELLER_CANCELLABLE.includes(order.status)) throw new ApiError({ status: 409, code: 'ORDER_INVALID_TRANSITION', detail: orderId });
      const now = new Date().toISOString();
      updateSalesOrder(orderId, (o) => ({
        ...o,
        status: 'CANCELLED',
        invoices: o.invoices.map((inv) => ({ ...inv, status: 'CANCELLED' as const })),
        // The buyer's timeline shows who cancelled and why (the buyer-side reason list is for buyer cancellations).
        history: [...o.history, { status: 'CANCELLED' as OrderStatus, at: now, note: `${o.seller.name} — ${message}` }],
      }));
      patchSalesState(orderId, { sellerCancel: { reason, message, at: now } });
    },
    // TODO(api): POST /api/v1/orders/{id}/cancel with actor=SELLER
    ({ orderId, reason, message }) => http(`/api/v1/orders/${encodeURIComponent(orderId)}/cancel`, { method: 'POST', body: { reason, message, actor: 'SELLER' } }),
  );
}

/** DLG-209 Odpowiedź na spór: the dispute moves to UNDER_REVIEW for the moderator (PF-08). */
export function useDisputeResponseMutation() {
  return useSalesMutation<{ orderId: string; position: DisputePosition; comment: string; attachments: string[] }>(
    ({ orderId, position, comment, attachments }) => {
      const order = allSalesOrders().find((o) => o.id === orderId);
      if (!order?.dispute) throw new ApiError({ status: 409, code: 'DISPUTE_NOT_OPEN', detail: orderId });
      updateSalesOrder(orderId, (o) => ({ ...o, dispute: o.dispute ? { ...o.dispute, status: 'UNDER_REVIEW' } : o.dispute }));
      patchSalesState(orderId, { sellerResponse: { position, comment, attachments, at: new Date().toISOString() } });
    },
    // TODO(api): POST /api/v1/disputes/{number}/seller-response
    ({ orderId, ...body }) => http(`/api/v1/orders/${encodeURIComponent(orderId)}/dispute/response`, { method: 'POST', body }),
  );
}
