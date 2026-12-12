import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { readSubscription } from '@/api/company/fixtures';
import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http } from '@/api/http';
import { ApiError } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import { productFixtures } from '@/api/warehouse/products';


import { reject } from './counterparties';
import { counterpartyFixtures, PICKUP_DELIVERY, salesOrderFixtures } from './fixtures';
import {
  checkDate,
  createFixtureDocument,
  invalidateTradeOrders,
  lineMoney,
  money,
  norm,
  price4,
  pageOf,
  seesCost,
  seesPrices,
  todayIso,
  vatOf,
} from './orders-common';
import { resolveFixture } from './pricing';
import type {
  SalesOrdersQuery,
  PageResponse,
  SalesOrder,
  SalesOrderDelivery,
  SalesOrderDeliveryInput,
  SalesOrderInput,
  SalesOrderLine,
  SalesOrderStatus,
  SalesOrderSummary,
} from './types';

// ================================================================ Zamówienia klientów (SCR-T06, SCR-T07)
// `/api/v1/inventory/sales-orders` (SalesOrderController).

const BASE = '/api/v1/inventory/sales-orders';

/** The states that carry no availability: the order is over (the server sends null). */
export const AVAILABILITY_HIDDEN = new Set<SalesOrderStatus>(['ISSUED', 'CLOSED', 'CANCELLED']);

// ---------------------------------------------------------------- fixtures (the server's rules, in memory)

const FIXTURE_STOCK: Record<string, number> = { 'prd-folia': 400, 'prd-tasma': 60, 'prd-karton': 0 };
const OPEN = new Set<SalesOrderStatus>(['CONFIRMED', 'PARTIALLY_ISSUED']);

function summaryOf(order: SalesOrder): SalesOrderSummary {
  return {
    id: order.id,
    number: order.number,
    status: order.status,
    counterpartyId: order.counterpartyId,
    counterpartyName: order.counterpartyName,
    warehouseId: order.warehouseId,
    orderDate: order.orderDate,
    dueDate: order.dueDate,
    ...(seesPrices() ? { totalNet: order.totalNet, totalGross: order.totalGross } : {}),
    invoiceStatus: order.invoiceStatus,
    lineCount: order.lines.length,
    deliveryMode: order.delivery.mode,
    deliveryStatus: order.delivery.status,
  };
}

/** The answer for the signed-in role: no price keys for an operator, no cost keys without cost visibility. */
function viewOf(order: SalesOrder): SalesOrder {
  const prices = seesPrices();
  const cost = prices && seesCost();
  const hide = AVAILABILITY_HIDDEN.has(order.status);
  const others = salesOrderFixtures.all().filter(o => o.id !== order.id && OPEN.has(o.status));
  const lines = order.lines.map<SalesOrderLine>(line => {
    const reserved = others
      .flatMap(o => o.lines)
      .filter(l => l.productId === line.productId)
      .reduce((sum, l) => sum + Math.max(0, l.baseQuantity - l.issuedBase), 0);
    const now = FIXTURE_STOCK[line.productId] ?? 100;
    const after = now - reserved;
    const next: SalesOrderLine = hide
      ? { ...line, availableNow: null, availableAfterOtherOrders: null, shortage: null }
      : { ...line, availableNow: now, availableAfterOtherOrders: after, shortage: after < line.baseQuantity - line.issuedBase };
    if (!prices) {
      const {
        netPrice: _a, discountPct: _b, priceSource: _c, vatRate: _d, lineNet: _e, lineVat: _f, lineGross: _g,
        unitCost: _h, marginPct: _i, belowCost: _j, ...rest
      } = next;
      void [_a, _b, _c, _d, _e, _f, _g, _h, _i, _j];
      return rest as SalesOrderLine;
    }
    if (!cost) {
      const { unitCost: _a, marginPct: _b, belowCost: _c, ...rest } = next;
      void [_a, _b, _c];
      return rest as SalesOrderLine;
    }
    return next;
  });
  if (prices) return { ...order, lines };
  const { totalNet: _n, totalVat: _v, totalGross: _g, advanceGross: _a, ...rest } = order;
  void [_n, _v, _g, _a];
  return { ...rest, lines } as SalesOrder;
}

const DELIVERY_FIELDS = ['street', 'postalCode', 'city', 'lat', 'lng'] as const;

/** What the server stores of the requested delivery (PICKUP clears the address); OWN_FLEET needs the TRANSPORT module (402). */
function applyDelivery(input: SalesOrderDeliveryInput | null | undefined, current: SalesOrderDelivery): SalesOrderDelivery {
  if (!input || input.mode === 'PICKUP' || !input.mode) return { ...PICKUP_DELIVERY, status: current.status === 'NONE' ? 'NONE' : current.status };
  if (!readSubscription().modules.includes('TRANSPORT')) {
    throw new ApiError({ status: 402, code: 'MODULE_NOT_ENABLED', detail: 'TRANSPORT', extra: { module: 'TRANSPORT' } });
  }
  const text = (value: string | null | undefined) => value?.trim() || null;
  return {
    ...current,
    mode: 'OWN_FLEET',
    street: text(input.street),
    postalCode: text(input.postalCode),
    city: text(input.city),
    lat: input.lat ?? null,
    lng: input.lng ?? null,
    date: input.date || null,
    windowFrom: input.windowFrom || '08:00',
    windowTo: input.windowTo || '16:00',
    note: text(input.note),
  };
}

/** 422 DELIVERY_ADDRESS_REQUIRED at confirm, listing every missing field of `delivery.*`. */
function requireDeliveryAddress(delivery: SalesOrderDelivery) {
  const missing = DELIVERY_FIELDS.filter(field => delivery[field] === null || delivery[field] === '');
  if (missing.length) {
    throw new ApiError({
      status: 422,
      code: 'DELIVERY_ADDRESS_REQUIRED',
      detail: 'A delivery address with coordinates is required',
      errors: missing.map(field => ({ field: `delivery.${field}`, code: 'DELIVERY_ADDRESS_REQUIRED', message: `${field} is required` })),
    });
  }
}

const DELIVERY_LOCKED = new Set(['IN_TRANSIT', 'DELIVERED']);

function changeDeliveryFixture(id: string, input: SalesOrderDeliveryInput): SalesOrder {
  const order = mustFind(id);
  if (order.status === 'CANCELLED' || order.status === 'CLOSED') throw invalid();
  if (DELIVERY_LOCKED.has(order.delivery.status)) {
    throw reject(409, 'SALES_ORDER_DELIVERY_LOCKED', 'The shipment is already on the road');
  }
  if (order.status !== 'DRAFT' && input.mode !== 'PICKUP') {
    throw reject(409, 'SALES_ORDER_NOT_EDITABLE', 'A confirmed order can only be switched to pickup');
  }
  const next = applyDelivery(input, order.delivery);
  return salesOrderFixtures.update(o => o.id === id, o => ({ ...o, delivery: { ...next, status: input.mode === 'PICKUP' ? 'NONE' : next.status, shipmentNumber: input.mode === 'PICKUP' ? null : next.shipmentNumber } }))!;
}

function listFixture(params: Required<SalesOrdersQuery>): PageResponse<SalesOrderSummary> {
  const all = salesOrderFixtures
    .all()
    .filter(
      o =>
        (!params.status || o.status === params.status) &&
        (!params.counterpartyId || o.counterpartyId === params.counterpartyId) &&
        (!params.from || o.orderDate >= params.from) &&
        (!params.to || o.orderDate <= params.to) &&
        (!params.deliveryStatus || params.deliveryStatus.split(',').includes(o.delivery.status))
    )
    .sort((a, b) => b.orderDate.localeCompare(a.orderDate) || (b.number ?? '').localeCompare(a.number ?? ''))
    .map(summaryOf);
  return pageOf(all, params.page, params.size);
}

function mustFind(id: string): SalesOrder {
  const order = salesOrderFixtures.find(o => o.id === id);
  if (!order) throw reject(404, 'SALES_ORDER_NOT_FOUND', 'Sales order not found');
  return order;
}

const nextNumber = () => {
  const now = new Date();
  const seq = salesOrderFixtures.all().filter(o => o.number).length + 1;
  return `ZS/${now.getFullYear()}/${String(now.getMonth() + 1).padStart(2, '0')}/${String(seq).padStart(4, '0')}`;
};

function saveFixture(id: string | undefined, input: SalesOrderInput): SalesOrder {
  const existing = id ? mustFind(id) : undefined;
  if (existing && existing.status !== 'DRAFT') {
    throw reject(409, 'SALES_ORDER_NOT_EDITABLE', 'Only a draft order can be edited');
  }
  const cp = counterpartyFixtures.find(c => c.id === input.counterpartyId);
  if (!cp) throw reject(404, 'COUNTERPARTY_NOT_FOUND', 'Counterparty not found');
  if (cp.status === 'ARCHIVED') throw reject(422, 'COUNTERPARTY_ARCHIVED', 'The counterparty is archived');
  if (!cp.isCustomer) throw reject(422, 'COUNTERPARTY_ROLE_REQUIRED', 'The counterparty is not a customer');
  const orderDate = input.orderDate || todayIso();
  checkDate(orderDate, 'orderDate');
  checkDate(input.dueDate, 'dueDate');
  if (input.dueDate && input.dueDate < orderDate) {
    throw reject(422, 'PRICE_PERIOD_INVALID', 'dueDate is before orderDate', {
      dueDate: 'dueDate must not be before orderDate',
    });
  }
  const resolved = resolveFixture({
    counterpartyId: cp.id,
    date: orderDate,
    lines: input.lines.filter(l => l.netPrice == null).map(l => ({ productId: l.productId, unit: l.unit, quantity: l.quantity })),
  });
  let at = 0;
  const lines = input.lines.map<SalesOrderLine>((line, i) => {
    const product = productFixtures.find(p => p.id === line.productId);
    if (!product) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
    if (product.status === 'ARCHIVED') {
      throw reject(422, 'SALES_ORDER_PRODUCT_ARCHIVED', `Product ${product.sku} is archived`);
    }
    if (!(line.quantity > 0)) {
      throw reject(422, 'PRICE_QUANTITY_INVALID', 'quantity must be greater than 0', { quantity: 'quantity must be greater than 0' });
    }
    const manual = line.netPrice != null;
    const r = manual ? null : resolved[at++]!;
    const netPrice = manual ? price4(line.netPrice!) : (r!.unitNetPrice ?? null);
    const discountPct = line.discountPct ?? 0;
    const amounts = netPrice === null ? null : lineMoney(netPrice, line.quantity, discountPct, vatOf(product.vatRate) * 100);
    const lineNet = amounts?.net ?? null;
    const lineVat = amounts?.vat ?? null;
    const effective = netPrice === null ? null : netPrice * (1 - discountPct / 100);
    const unitCost = product.unitCost ?? null;
    return {
      id: existing?.lines[i]?.id ?? fixtureId('sol'),
      lineNo: i + 1,
      productId: product.id,
      sku: product.sku,
      name: product.name,
      unit: norm(line.unit) || product.baseUnit,
      quantity: line.quantity,
      baseQuantity: line.quantity,
      issuedBase: 0,
      invoicedBase: 0,
      netPrice,
      discountPct,
      priceSource: manual ? 'MANUAL' : (r!.priceSource ?? 'MANUAL'),
      vatRate: product.vatRate,
      lineNet,
      lineVat,
      lineGross: amounts?.gross ?? null,
      unitCost,
      marginPct:
        effective && unitCost != null ? Math.round(((effective - unitCost) / effective) * 1000) / 10 : null,
      belowCost: effective !== null && unitCost != null ? effective < unitCost : null,
    };
  });
  const totalNet = money(lines.reduce((sum, l) => sum + (l.lineNet ?? 0), 0));
  const totalVat = money(lines.reduce((sum, l) => sum + (l.lineVat ?? 0), 0));
  return salesOrderFixtures.upsert(
    {
      id: existing?.id ?? fixtureId('so'),
      number: existing?.number ?? null,
      status: 'DRAFT',
      counterpartyId: cp.id,
      counterpartyName: cp.name,
      warehouseId: input.warehouseId,
      warehouseCode: input.warehouseId,
      orderDate,
      dueDate: input.dueDate || null,
      paymentTermDays: input.paymentTermDays ?? cp.paymentTermDays,
      customerRef: norm(input.customerRef) || null,
      note: norm(input.note) || null,
      totalNet,
      totalVat,
      totalGross: money(totalNet + totalVat),
      invoiceStatus: 'NONE',
      advanceGross: existing?.advanceGross ?? 0,
      lines,
      documents: existing?.documents ?? [],
      delivery: applyDelivery(input.delivery, existing?.delivery ?? PICKUP_DELIVERY),
    },
    o => o.id
  );
}

const invalid = () => reject(409, 'SALES_ORDER_INVALID_TRANSITION', 'The order cannot move to that status now');

function transitionFixture(id: string, verb: 'confirm' | 'cancel' | 'close'): SalesOrder {
  const order = mustFind(id);
  const hasDraftDoc = order.documents.some(d => d.status === 'DRAFT');
  if (verb === 'confirm') {
    if (order.status !== 'DRAFT') throw invalid();
    const cp = counterpartyFixtures.find(c => c.id === order.counterpartyId);
    if (!cp || cp.status === 'ARCHIVED') throw reject(422, 'COUNTERPARTY_ARCHIVED', 'The counterparty is archived');
    if (!cp.isCustomer) throw reject(422, 'COUNTERPARTY_ROLE_REQUIRED', 'The counterparty is not a customer');
    if (order.lines.length === 0) throw reject(422, 'SALES_ORDER_EMPTY', 'The order has no lines');
    for (const line of order.lines) {
      if (productFixtures.find(p => p.id === line.productId)?.status === 'ARCHIVED') {
        throw reject(422, 'SALES_ORDER_PRODUCT_ARCHIVED', `Product ${line.sku} is archived`);
      }
      if (line.netPrice == null) {
        throw reject(422, 'SALES_ORDER_LINE_PRICE_MISSING', `Line ${line.lineNo} has no price`);
      }
    }
    if (order.delivery.mode === 'OWN_FLEET') requireDeliveryAddress(order.delivery);
    return salesOrderFixtures.update(
      o => o.id === id,
      o => ({
        ...o,
        status: 'CONFIRMED',
        number: o.number ?? nextNumber(),
        delivery: o.delivery.mode === 'OWN_FLEET' ? { ...o.delivery, status: 'REQUESTED' } : o.delivery,
      })
    )!;
  }
  const from: SalesOrderStatus[] = verb === 'cancel' ? ['DRAFT', 'CONFIRMED'] : ['PARTIALLY_ISSUED'];
  if (!from.includes(order.status)) throw invalid();
  if (hasDraftDoc) {
    throw reject(409, 'SALES_ORDER_OPEN_DOCUMENT', 'The order has a draft issue document; delete it first');
  }
  if (verb === 'cancel' && (order.advanceGross ?? 0) > 0) {
    throw reject(409, 'SALES_ORDER_HAS_ADVANCES',
      'Skoryguj fakturę zaliczkową do zera lub ją anuluj; zwrot wpłaty — w rozrachunkach');
  }
  return salesOrderFixtures.update(o => o.id === id, o => ({ ...o, status: verb === 'cancel' ? 'CANCELLED' : 'CLOSED' }))!;
}

function issueFixture(id: string): { documentId: string } {
  const order = mustFind(id);
  if (!OPEN.has(order.status)) throw invalid();
  if (order.documents.some(d => d.status === 'DRAFT')) {
    throw reject(409, 'SALES_ORDER_OPEN_DOCUMENT', 'The order has a draft issue document; delete it first');
  }
  const view = viewOf(order);
  const issuable = view.lines.some(l => Math.min(l.baseQuantity - l.issuedBase, l.availableNow ?? 0) > 0);
  if (!issuable) throw reject(409, 'SALES_ORDER_NOTHING_TO_ISSUE', 'There is nothing to issue: no stock for the open lines');
  const doc = createFixtureDocument('SALES', order);
  salesOrderFixtures.update(o => o.id === id, o => ({ ...o, documents: [...o.documents, doc] }));
  return { documentId: doc.id };
}

// ---------------------------------------------------------------- queries

export function useSalesOrdersQuery(params: SalesOrdersQuery = {}) {
  const tenant = useTenantId();
  const normalized: Required<SalesOrdersQuery> = {
    status: params.status ?? '',
    counterpartyId: params.counterpartyId ?? '',
    from: params.from ?? '',
    to: params.to ?? '',
    page: params.page ?? 0,
    size: params.size ?? 20,
    deliveryStatus: params.deliveryStatus ?? '',
  };
  return useQuery({
    queryKey: [...queryKeys.trade.salesOrders(tenant), 'list', normalized],
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<SalesOrderSummary>> => {
      if (!fixturesEnabled()) {
        return http<PageResponse<SalesOrderSummary>>(BASE, {
          query: {
            status: normalized.status || undefined,
            counterpartyId: normalized.counterpartyId || undefined,
            from: normalized.from || undefined,
            to: normalized.to || undefined,
            deliveryStatus: normalized.deliveryStatus || undefined,
            page: normalized.page,
            size: normalized.size,
          },
        });
      }
      return fixtureResponse(() => listFixture(normalized));
    },
  });
}

export function useSalesOrderQuery(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.trade.salesOrders(tenant), 'detail', id],
    queryFn: async (): Promise<SalesOrder | null> => {
      if (!fixturesEnabled()) return http<SalesOrder>(`${BASE}/${encodeURIComponent(id!)}`);
      return fixtureResponse(() => {
        const order = salesOrderFixtures.find(o => o.id === id);
        return order ? viewOf(order) : null;
      });
    },
  });
}

// ---------------------------------------------------------------- mutations

/** Create (no `id`) or replace the draft (`id`: the lines are replaced as sent). */
export function useSaveSalesOrder() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, ...body }: SalesOrderInput & { id?: string }): Promise<SalesOrder> => {
      if (!fixturesEnabled()) {
        return http<SalesOrder>(id ? `${BASE}/${encodeURIComponent(id)}` : BASE, {
          method: id ? 'PUT' : 'POST',
          body,
        });
      }
      return fixtureResponse(() => viewOf(saveFixture(id, body)));
    },
    onSuccess: () => invalidateTradeOrders(queryClient, tenant),
  });
}

export type SalesOrderVerb = 'confirm' | 'cancel' | 'close';

/**
 * `PUT /sales-orders/{id}/delivery`: changes the delivery of the order (a draft takes any; a confirmed one can be
 * switched to pickup). 402 MODULE_NOT_ENABLED without TRANSPORT, 409 SALES_ORDER_DELIVERY_LOCKED once picked up.
 */
export function useChangeSalesOrderDelivery() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, delivery }: { id: string; delivery: SalesOrderDeliveryInput }): Promise<SalesOrder> => {
      if (!fixturesEnabled()) {
        return http<SalesOrder>(`${BASE}/${encodeURIComponent(id)}/delivery`, { method: 'PUT', body: delivery });
      }
      return fixtureResponse(() => viewOf(changeDeliveryFixture(id, delivery)));
    },
    onSuccess: () => invalidateTradeOrders(queryClient, tenant),
  });
}

/** `POST /sales-orders/{id}/confirm|cancel|close`. */
export function useSalesOrderAction(verb: SalesOrderVerb) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<SalesOrder> => {
      if (!fixturesEnabled()) return http<SalesOrder>(`${BASE}/${encodeURIComponent(id)}/${verb}`, { method: 'POST' });
      return fixtureResponse(() => viewOf(transitionFixture(id, verb)));
    },
    onSuccess: () => invalidateTradeOrders(queryClient, tenant),
  });
}

/** `POST /sales-orders/{id}/issue` ("Wydaj"): a WZ draft of what is still to issue; answers its id. */
export function useIssueSalesOrder() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<{ documentId: string }> => {
      if (!fixturesEnabled()) {
        return http<{ documentId: string }>(`${BASE}/${encodeURIComponent(id)}/issue`, { method: 'POST' });
      }
      return fixtureResponse(() => issueFixture(id));
    },
    onSuccess: () => invalidateTradeOrders(queryClient, tenant, true),
  });
}
