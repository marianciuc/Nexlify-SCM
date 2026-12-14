import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { gross23, lineNet, sumMoney, vat23 } from '@/api/catalog/offers-pricing';
import { registerDispute } from '@/api/disputes/fixtures';
import { fixtureScenario, isScenario } from '@/api/fixture-scenario';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { ApiError, http } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import type { OrderStatus } from '@/types/scm-domain';

import {
  BUYER_COMPANY,
  DELIVERY_LOCATIONS,
  DEMO_NEXT_STATUS,
  QUOTE_CHANGE_SURCHARGE,
  advanceOrder,
  buildCheckoutQuote,
  createOrders,
  purchaseOrdersFixtures,
  reserveSubmitted,
  trackingFor,
  withHistoryUpTo,
} from './purchase-fixtures';
import type {
  CancelReason,
  CheckoutQuote,
  DeliveryLocation,
  OpenDisputeInput,
  PlaceOrdersInput,
  PurchaseLineInput,
  PurchaseOrder,
  ShipmentTracking,
} from './purchase-types';

const QUOTE_LATENCY_MS = import.meta.env.MODE === 'test' ? 0 : 700;

/** 409 DELIVERY_QUOTE_CHANGED with the old / new price per seller (DLG-103). */
export class DeliveryQuoteChangedError extends ApiError {
  readonly changes: Array<{ sellerId: string; sellerName: string; oldPrice: string; newPrice: string }>;
  constructor(changes: DeliveryQuoteChangedError['changes']) {
    super({ status: 409, code: 'DELIVERY_QUOTE_CHANGED', detail: 'Delivery quote expired' });
    this.changes = changes;
  }
}

const fixtureError = (status: number, code: string) => new ApiError({ status, code, detail: code, correlationId: fixtureId('corr') });

// ---------- Checkout ----------

export function useDeliveryLocationsQuery() {
  const tenant = useTenantId();
  return useQuery<DeliveryLocation[]>({
    queryKey: queryKeys.purchasing.locations(tenant),
    queryFn: async () => {
      // TODO(api): GET /api/v1/companies/me/locations (SCR-805).
      if (!fixturesEnabled()) return http<DeliveryLocation[]>('/api/v1/companies/me/locations');
      return fixtureResponse(() =>
        isScenario('geoMissing') ? DELIVERY_LOCATIONS.map((l, i) => (i === 0 ? { ...l, hasGeo: false } : l)) : DELIVERY_LOCATIONS
      );
    },
    staleTime: 5 * 60 * 1000,
  });
}

/** SCR-105: delivery quote per seller for the cart lines (L: "Liczymy koszty dostawy…"). */
export function useCheckoutQuoteQuery(lines: PurchaseLineInput[], locationId: string | undefined) {
  const tenant = useTenantId();
  return useQuery<CheckoutQuote>({
    queryKey: queryKeys.purchasing.quote(tenant, { lines, locationId }),
    enabled: lines.length > 0 && Boolean(locationId),
    queryFn: async () => {
      if (!fixturesEnabled()) {
        // TODO(api): POST /api/v1/checkout/quote (orders → logistics delivery quote).
        return http<CheckoutQuote>('/api/v1/checkout/quote', { method: 'POST', body: { lines, locationId } });
      }
      const latency = isScenario('quoteLoading') ? 60 * 60 * 1000 : QUOTE_LATENCY_MS;
      return fixtureResponse(() => buildCheckoutQuote(lines, { fallbackAll: isScenario('fallback') }), latency);
    },
    staleTime: 30 * 60 * 1000,
  });
}

export interface PlaceOrdersResult {
  checkoutGroupId: string;
  orders: PurchaseOrder[];
}

/** SCR-105.05 "Złóż zamówienia" — one order per seller, `Idempotency-Key` per click. */
export function usePlaceOrdersMutation() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ input, idempotencyKey }: { input: PlaceOrdersInput; idempotencyKey: string }): Promise<PlaceOrdersResult> => {
      if (!fixturesEnabled()) {
        // TODO(api): POST /api/v1/checkout (returns the checkout group with its orders).
        return http<PlaceOrdersResult>('/api/v1/checkout', { method: 'POST', body: input, idempotencyKey });
      }
      return fixtureResponse(() => {
        const scenario = fixtureScenario();
        if (scenario === 'tooManyUnpaid') throw fixtureError(422, 'ORDER_RISK_TOO_MANY_UNPAID');
        if (scenario === 'notVerified') throw fixtureError(403, 'COMPANY_NOT_VERIFIED');
        const location = DELIVERY_LOCATIONS.find((l) => l.id === input.locationId) ?? DELIVERY_LOCATIONS[0]!;
        if (scenario === 'geoMissing' && location.id === DELIVERY_LOCATIONS[0]!.id) throw fixtureError(422, 'GEO_MISSING');
        const quote = buildCheckoutQuote(input.lines);
        const first = quote.quotes[0];
        if (scenario === 'quoteChanged' && first && !input.acceptChangedQuote) {
          throw new DeliveryQuoteChangedError([
            { sellerId: first.sellerId, sellerName: first.sellerName, oldPrice: first.price, newPrice: sumMoney([first.price, QUOTE_CHANGE_SURCHARGE]) },
          ]);
        }
        const groupId = fixtureId('grp');
        const orders = createOrders(
          groupId,
          location,
          quote.quotes.map((q, i) => {
            const window = q.windows.find((w) => w.id === input.windows[q.sellerId]) ?? q.windows.find((w) => w.id === q.defaultWindowId)!;
            const surcharge = input.acceptChangedQuote && i === 0 ? QUOTE_CHANGE_SURCHARGE : '0';
            return {
              sellerId: q.sellerId,
              lines: input.lines.filter((l) => l.offerId.endsWith(`--${q.sellerId}`)),
              window: { start: window.start, end: window.end },
              deliveryNet: sumMoney([q.price, surcharge]),
            };
          })
        );
        if (scenario === 'riskReview' && orders[0]) {
          // PF-09: the first order is held for manual risk review (tier D) — persisted so SCR-605 lists it.
          purchaseOrdersFixtures.update((o) => o.id === orders[0]!.id, (o) => ({ ...o, riskReview: true }));
          orders[0] = { ...orders[0], riskReview: true };
        }
        reserveSubmitted(groupId);
        return { checkoutGroupId: groupId, orders };
      });
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.orders(tenant) }),
  });
}

// ---------- Orders ----------

/** Status overrides for the S-variant screenshots of SCR-108 (`?scenario=`). */
function scenarioOrder(order: PurchaseOrder): PurchaseOrder {
  const scenario = fixtureScenario();
  switch (scenario) {
    case 'shipped':
      return withHistoryUpTo(order, 'SHIPPED');
    case 'riskReview':
      return { ...order, status: 'SUBMITTED', riskReview: true };
    case 'paymentFailed':
      return {
        ...order,
        status: 'PAYMENT_FAILED',
        paymentFailure: 'CARD_DECLINED',
        paidGross: '0.00',
        invoices: order.invoices.map((i) => ({ ...i, paid: '0.00', status: 'ISSUED' as const })),
      };
    case 'delivered':
      return withHistoryUpTo(order, 'DELIVERED');
    case 'disputed':
      return { ...withHistoryUpTo(order, 'DELIVERED'), status: 'DISPUTED', dispute: { number: 'SPR/2026/11/0009', status: 'OPEN', reason: 'damage' } };
    default:
      return order;
  }
}

/** Buyer's purchase orders (also for SCR-107 when its batch moves to this model). */
export function usePurchaseOrdersQuery() {
  const tenant = useTenantId();
  return useQuery<PurchaseOrder[]>({
    queryKey: queryKeys.purchasing.orders(tenant),
    queryFn: async () => {
      // TODO(api): GET /api/v1/orders?role=buyer returns the old order shape; map when the API is ready.
      if (!fixturesEnabled()) return http<PurchaseOrder[]>('/api/v1/orders', { query: { role: 'buyer' } });
      return fixtureResponse(() => purchaseOrdersFixtures.all());
    },
  });
}

export function usePurchaseOrderQuery(orderId: string) {
  const tenant = useTenantId();
  return useQuery<PurchaseOrder>({
    queryKey: queryKeys.purchasing.order(tenant, orderId),
    enabled: Boolean(orderId),
    queryFn: async () => {
      if (!fixturesEnabled()) return http<PurchaseOrder>(`/api/v1/orders/${encodeURIComponent(orderId)}`);
      return fixtureResponse(() => {
        const order = purchaseOrdersFixtures.find((o) => o.id === orderId);
        if (!order) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: orderId });
        return scenarioOrder(order);
      });
    },
    retry: (count, error) => !(error instanceof ApiError && error.status === 404) && count < 2,
  });
}

/** SCR-106: orders of one checkout; polls while any is still SUBMITTED (live SUBMITTED → RESERVED). */
export function useCheckoutGroupQuery(groupId: string) {
  const tenant = useTenantId();
  return useQuery<PurchaseOrder[]>({
    queryKey: queryKeys.purchasing.checkoutGroup(tenant, groupId),
    enabled: Boolean(groupId),
    queryFn: async () => {
      if (!fixturesEnabled()) return http<PurchaseOrder[]>(`/api/v1/checkout/${encodeURIComponent(groupId)}/orders`);
      return fixtureResponse(() => {
        const orders = purchaseOrdersFixtures
          .all()
          .filter((o) => o.checkoutGroupId === groupId)
          .sort((a, b) => a.number.localeCompare(b.number));
        if (isScenario('riskReview')) return orders.map((o, i) => (i === 0 ? { ...o, status: 'SUBMITTED' as OrderStatus, riskReview: true } : o));
        if (isScenario('outOfStock')) return orders.map((o, i) => (i === orders.length - 1 && orders.length > 1 ? { ...o, status: 'CANCELLED_OUT_OF_STOCK' as OrderStatus } : o));
        return orders;
      });
    },
    refetchInterval: (query) => (query.state.data?.some((o) => o.status === 'SUBMITTED' && !o.riskReview) ? 1000 : false),
  });
}

function useOrderMutation<TInput extends { orderId: string }>(
  run: (input: TInput) => PurchaseOrder | undefined,
  real: (input: TInput) => Promise<PurchaseOrder>
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (input: TInput) => {
      if (!fixturesEnabled()) return real(input);
      return fixtureResponse(() => {
        const updated = run(input);
        if (!updated) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: input.orderId });
        return updated;
      });
    },
    onSuccess: () =>
      Promise.all([
        // Shared root: the seller projection (SCR-213/214, another tenant) reads the same orders.
        queryClient.invalidateQueries({ queryKey: queryKeys.purchasing.root }),
        // Shared dispute store (DLG-106 registers there).
        queryClient.invalidateQueries({ queryKey: ['disputes'] }),
      ]),
  });
}

const CANCELLABLE: OrderStatus[] = ['SUBMITTED', 'RESERVED', 'AWAITING_PAYMENT', 'PAYMENT_FAILED', 'PAID', 'IN_PROCESSING'];

/** DLG-104 Anuluj zamówienie (409 ORDER_INVALID_TRANSITION once the driver picked it up). */
export function useCancelOrderMutation() {
  return useOrderMutation<{ orderId: string; reason: CancelReason }>(
    ({ orderId, reason }) => {
      const order = purchaseOrdersFixtures.find((o) => o.id === orderId);
      if (!order) return undefined;
      if (!CANCELLABLE.includes(order.status) || isScenario('cancelRejected') || isScenario('shipped')) {
        throw fixtureError(409, 'ORDER_INVALID_TRANSITION');
      }
      return purchaseOrdersFixtures.update(
        (o) => o.id === orderId,
        (o) => ({
          ...o,
          status: 'CANCELLED',
          cancelReason: reason,
          invoices: o.invoices.map((inv) => ({ ...inv, status: 'CANCELLED' as const })),
          history: [...o.history, { status: 'CANCELLED' as OrderStatus, at: new Date().toISOString(), note: o.placedBy }],
        })
      );
    },
    // TODO(api): POST /api/v1/orders/{id}/cancel
    ({ orderId, reason }) => http(`/api/v1/orders/${encodeURIComponent(orderId)}/cancel`, { method: 'POST', body: { reason } })
  );
}

/** T3: the buyer submits a reviewed ERP-import draft (server re-prices, clears the review flags, starts the saga). */
export function useSubmitDraftOrderMutation() {
  return useOrderMutation<{ orderId: string }>(
    ({ orderId }) => {
      const order = purchaseOrdersFixtures.find((o) => o.id === orderId);
      if (order && (order.status !== 'DRAFT' || order.riskReview)) throw fixtureError(409, 'ORDER_INVALID_TRANSITION');
      return purchaseOrdersFixtures.update(
        (o) => o.id === orderId,
        ({ importFlags: _flags, ...o }) => ({
          ...o,
          status: 'SUBMITTED',
          history: [...o.history, { status: 'SUBMITTED' as OrderStatus, at: new Date().toISOString(), note: o.placedBy }],
        })
      );
    },
    ({ orderId }) => http<PurchaseOrder>(`/api/v1/orders/${encodeURIComponent(orderId)}/submit`, { method: 'POST' })
  );
}

/** DLG-105 Potwierdź odbiór (DELIVERED → COMPLETED). */
export function useConfirmReceiptMutation() {
  return useOrderMutation<{ orderId: string }>(
    ({ orderId }) => {
      const order = purchaseOrdersFixtures.find((o) => o.id === orderId);
      if (order && order.status !== 'DELIVERED') throw fixtureError(409, 'ORDER_INVALID_TRANSITION');
      return purchaseOrdersFixtures.update(
        (o) => o.id === orderId,
        (o) => ({ ...o, status: 'COMPLETED', history: [...o.history, { status: 'COMPLETED' as OrderStatus, at: new Date().toISOString(), note: o.placedBy }] })
      );
    },
    // Existing gateway endpoint: PATCH /api/v1/orders/{id}/confirm
    ({ orderId }) => http(`/api/v1/orders/${encodeURIComponent(orderId)}/confirm`, { method: 'PATCH' })
  );
}

/** DLG-106 Zgłoś spór (≤ 72 h after delivery). */
export function useOpenDisputeMutation() {
  return useOrderMutation<OpenDisputeInput>(
    (input) => {
      const order = purchaseOrdersFixtures.find((o) => o.id === input.orderId);
      if (!order) return undefined;
      if (order.dispute || isScenario('disputeExists')) throw fixtureError(409, 'DISPUTE_EXISTS');
      if (order.status !== 'DELIVERED' || isScenario('disputeClosed')) throw fixtureError(409, 'DISPUTE_WINDOW_CLOSED');
      const claimed = order.lines.find((l) => l.offerId === input.offerId);
      const claimGross = claimed ? gross23(lineNet(claimed.unitPrice, input.quantity)) : '0.00';
      const goods = order.invoices.find((i) => i.kind === 'GOODS');
      // Shared dispute store (api/disputes) — the moderator queue SCR-723 and the buyer SCR-122/123 read it.
      const created = registerDispute({
        orderId: order.id,
        orderNumber: order.number,
        buyer: { companyId: 'cmp-nowak', name: BUYER_COMPANY },
        seller: { companyId: `cmp-${order.seller.id.replace(/^seller-/, '')}`, name: order.seller.name },
        reason: input.reason,
        description: input.description,
        quantity: input.quantity,
        claimAmount: claimGross,
        photos: input.attachments.length,
        invoice:
          goods && claimed
            ? {
                number: goods.number,
                totalGross: goods.gross,
                line: {
                  name: claimed.productName,
                  quantity: input.quantity,
                  unitPriceNet: claimed.unitPrice,
                  vatRate: 23,
                  net: lineNet(claimed.unitPrice, input.quantity),
                  vat: vat23(lineNet(claimed.unitPrice, input.quantity)),
                  gross: claimGross,
                },
              }
            : undefined,
      });
      return purchaseOrdersFixtures.update(
        (o) => o.id === input.orderId,
        (o) => ({
          ...o,
          status: 'DISPUTED',
          dispute: {
            number: created.number,
            status: 'OPEN',
            reason: input.reason,
            openedAt: created.openedAt,
            offerId: input.offerId,
            quantity: input.quantity,
            description: input.description,
            claimGross,
          },
          history: [...o.history, { status: 'DISPUTED' as OrderStatus, at: new Date().toISOString(), note: o.placedBy }],
        })
      );
    },
    // TODO(api): POST /api/v1/orders/{id}/disputes
    (input) => http(`/api/v1/orders/${encodeURIComponent(input.orderId)}/disputes`, { method: 'POST', body: input })
  );
}

/** Fixture-only: simulate the next seller / logistics event so PF-01 can be clicked through alone. */
export function useAdvanceOrderDemoMutation() {
  return useOrderMutation<{ orderId: string }>(
    ({ orderId }) => advanceOrder(orderId),
    () => Promise.reject(new Error('Demo progression is available in fixture mode only'))
  );
}

export const canAdvanceDemo = (status: OrderStatus) => fixturesEnabled() && Boolean(DEMO_NEXT_STATUS[status]);

/** DRW-101 Śledzenie przesyłki. */
export function useShipmentTrackingQuery(orderId: string, enabled: boolean) {
  const tenant = useTenantId();
  return useQuery<ShipmentTracking>({
    queryKey: queryKeys.purchasing.tracking(tenant, orderId),
    enabled,
    queryFn: async () => {
      // Existing gateway endpoint: GET /api/v1/logistics/shipments/{orderId}/tracking (shape mapped by the API).
      if (!fixturesEnabled()) return http<ShipmentTracking>(`/api/v1/logistics/shipments/${encodeURIComponent(orderId)}/tracking`);
      return fixtureResponse(() => {
        const order = purchaseOrdersFixtures.find((o) => o.id === orderId);
        if (!order) throw new ApiError({ status: 404, code: 'NOT_FOUND', detail: orderId });
        const tracking = trackingFor(order);
        if (isScenario('onTime')) return { ...tracking, delay: undefined };
        if (isScenario('tilesUnavailable')) return { ...tracking, tilesUnavailable: true };
        return tracking;
      });
    },
    refetchInterval: 30 * 1000,
  });
}
