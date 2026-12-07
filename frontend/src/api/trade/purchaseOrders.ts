import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { fixtureId, fixtureResponse } from '@/api/fixture-store';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { http, httpDownload, saveBlob } from '@/api/http';
import { queryKeys } from '@/api/query-keys';
import { useTenantId } from '@/api/tenant';
import { productFixtures } from '@/api/warehouse/products';

import { reject } from './counterparties';
import { counterpartyFixtures, purchaseOrderFixtures } from './fixtures';
import {
  checkDate,
  createFixtureDocument,
  invalidateTradeOrders,
  lineMoney,
  money,
  norm,
  price4,
  pageOf,
  seesPrices,
  todayIso,
  vatOf,
} from './orders-common';
import type {
  OrdersQuery,
  PageResponse,
  PurchaseOrder,
  PurchaseOrderInput,
  PurchaseOrderLine,
  PurchaseOrderStatus,
  PurchaseOrderSummary,
} from './types';

// ================================================================ Zamówienia do dostawców (SCR-T08, SCR-T09)
// `/api/v1/inventory/purchase-orders` (PurchaseOrderController).

const BASE = '/api/v1/inventory/purchase-orders';

// ---------------------------------------------------------------- fixtures

const RECEIVING = new Set<PurchaseOrderStatus>(['SENT', 'PARTIALLY_RECEIVED']);

function summaryOf(order: PurchaseOrder): PurchaseOrderSummary {
  return {
    id: order.id,
    number: order.number,
    status: order.status,
    counterpartyId: order.counterpartyId,
    counterpartyName: order.counterpartyName,
    warehouseId: order.warehouseId,
    orderDate: order.orderDate,
    expectedDate: order.expectedDate,
    ...(seesPrices() ? { totalNet: order.totalNet, totalGross: order.totalGross } : {}),
    lineCount: order.lines.length,
  };
}

/** No price keys for a role without trade prices (the live server cuts them). */
function viewOf(order: PurchaseOrder): PurchaseOrder {
  if (seesPrices()) return order;
  const { totalNet: _n, totalVat: _v, totalGross: _g, ...rest } = order;
  void [_n, _v, _g];
  return {
    ...rest,
    lines: order.lines.map(line => {
      const { netPrice: _a, vatRate: _b, lineNet: _c, lineVat: _d, lineGross: _e, ...keep } = line;
      void [_a, _b, _c, _d, _e];
      return keep as PurchaseOrderLine;
    }),
  } as PurchaseOrder;
}

function mustFind(id: string): PurchaseOrder {
  const order = purchaseOrderFixtures.find(o => o.id === id);
  if (!order) throw reject(404, 'PURCHASE_ORDER_NOT_FOUND', 'Purchase order not found');
  return order;
}

const nextNumber = () => {
  const now = new Date();
  const seq = purchaseOrderFixtures.all().filter(o => o.number).length + 1;
  return `ZZ/${now.getFullYear()}/${String(now.getMonth() + 1).padStart(2, '0')}/${String(seq).padStart(4, '0')}`;
};

/** The last purchase price of the product: the demo data keeps it as the product's cost. */
const lastPurchasePrice = (productId: string) => productFixtures.find(p => p.id === productId)?.unitCost ?? null;

function saveFixture(id: string | undefined, input: PurchaseOrderInput): PurchaseOrder {
  const existing = id ? mustFind(id) : undefined;
  if (existing && existing.status !== 'DRAFT') {
    throw reject(409, 'PURCHASE_ORDER_NOT_EDITABLE', 'Only a draft order can be edited');
  }
  const cp = counterpartyFixtures.find(c => c.id === input.counterpartyId);
  if (!cp) throw reject(404, 'COUNTERPARTY_NOT_FOUND', 'Counterparty not found');
  if (cp.status === 'ARCHIVED') throw reject(422, 'COUNTERPARTY_ARCHIVED', 'The counterparty is archived');
  if (!cp.isSupplier) throw reject(422, 'COUNTERPARTY_ROLE_REQUIRED', 'The counterparty is not a supplier');
  const orderDate = input.orderDate || todayIso();
  checkDate(orderDate, 'orderDate');
  checkDate(input.expectedDate, 'expectedDate');
  if (input.expectedDate && input.expectedDate < orderDate) {
    throw reject(422, 'PRICE_PERIOD_INVALID', 'expectedDate is before orderDate', {
      expectedDate: 'expectedDate must not be before orderDate',
    });
  }
  const lines = input.lines.map<PurchaseOrderLine>((line, i) => {
    const product = productFixtures.find(p => p.id === line.productId);
    if (!product) throw reject(404, 'PRODUCT_NOT_FOUND', 'Product not found');
    if (product.status === 'ARCHIVED') {
      throw reject(422, 'PURCHASE_ORDER_PRODUCT_ARCHIVED', `Product ${product.sku} is archived`);
    }
    if (!(line.quantity > 0)) {
      throw reject(422, 'PRICE_QUANTITY_INVALID', 'quantity must be greater than 0', { quantity: 'quantity must be greater than 0' });
    }
    const netPrice = line.netPrice != null ? price4(line.netPrice) : lastPurchasePrice(product.id);
    const amounts = netPrice === null ? null : lineMoney(netPrice, line.quantity, 0, vatOf(product.vatRate) * 100);
    const lineNet = amounts?.net ?? null;
    const lineVat = amounts?.vat ?? null;
    return {
      id: existing?.lines[i]?.id ?? fixtureId('pol'),
      lineNo: i + 1,
      productId: product.id,
      sku: product.sku,
      name: product.name,
      unit: norm(line.unit) || product.baseUnit,
      quantity: line.quantity,
      baseQuantity: line.quantity,
      receivedBase: 0,
      overReceivedBase: 0,
      netPrice,
      vatRate: product.vatRate,
      lineNet,
      lineVat,
      lineGross: amounts?.gross ?? null,
    };
  });
  const totalNet = money(lines.reduce((sum, l) => sum + (l.lineNet ?? 0), 0));
  const totalVat = money(lines.reduce((sum, l) => sum + (l.lineVat ?? 0), 0));
  return purchaseOrderFixtures.upsert(
    {
      id: existing?.id ?? fixtureId('po'),
      number: existing?.number ?? null,
      status: 'DRAFT',
      counterpartyId: cp.id,
      counterpartyName: cp.name,
      warehouseId: input.warehouseId,
      warehouseCode: input.warehouseId,
      orderDate,
      expectedDate: input.expectedDate || null,
      supplierRef: norm(input.supplierRef) || null,
      note: norm(input.note) || null,
      totalNet,
      totalVat,
      totalGross: money(totalNet + totalVat),
      lines,
      documents: existing?.documents ?? [],
    },
    o => o.id
  );
}

const invalid = () => reject(409, 'PURCHASE_ORDER_INVALID_TRANSITION', 'The order cannot move to that status now');

function transitionFixture(id: string, verb: 'send' | 'cancel' | 'close'): PurchaseOrder {
  const order = mustFind(id);
  if (verb === 'send') {
    if (order.status !== 'DRAFT') throw invalid();
    if (order.lines.length === 0) throw reject(422, 'PURCHASE_ORDER_EMPTY', 'The order has no lines');
    for (const line of order.lines) {
      if (productFixtures.find(p => p.id === line.productId)?.status === 'ARCHIVED') {
        throw reject(422, 'PURCHASE_ORDER_PRODUCT_ARCHIVED', `Product ${line.sku} is archived`);
      }
      if (line.netPrice == null) {
        throw reject(422, 'PURCHASE_ORDER_PRICE_MISSING', `Line ${line.lineNo} has no price`);
      }
    }
    return purchaseOrderFixtures.update(o => o.id === id, o => ({ ...o, status: 'SENT', number: o.number ?? nextNumber() }))!;
  }
  const from: PurchaseOrderStatus[] = verb === 'cancel' ? ['DRAFT', 'SENT'] : ['PARTIALLY_RECEIVED'];
  if (!from.includes(order.status)) throw invalid();
  if (order.documents.some(d => d.status === 'DRAFT')) {
    throw reject(409, 'PURCHASE_ORDER_OPEN_DOCUMENT', 'The order has a draft receipt document; delete it first');
  }
  return purchaseOrderFixtures.update(o => o.id === id, o => ({ ...o, status: verb === 'cancel' ? 'CANCELLED' : 'CLOSED' }))!;
}

function receiveFixture(id: string): { documentId: string } {
  const order = mustFind(id);
  if (!RECEIVING.has(order.status)) throw invalid();
  if (order.documents.some(d => d.status === 'DRAFT')) {
    throw reject(409, 'PURCHASE_ORDER_OPEN_DOCUMENT', 'The order has a draft receipt document; delete it first');
  }
  if (!order.lines.some(l => l.baseQuantity - l.receivedBase > 0)) {
    throw reject(409, 'PURCHASE_ORDER_NOTHING_TO_RECEIVE', 'Everything ordered has been received');
  }
  const doc = createFixtureDocument('PURCHASE', order);
  purchaseOrderFixtures.update(o => o.id === id, o => ({ ...o, documents: [...o.documents, doc] }));
  return { documentId: doc.id };
}

// ---------------------------------------------------------------- queries

export function usePurchaseOrdersQuery(params: OrdersQuery<PurchaseOrderStatus> = {}) {
  const tenant = useTenantId();
  const normalized: Required<OrdersQuery<PurchaseOrderStatus>> = {
    status: params.status ?? '',
    counterpartyId: params.counterpartyId ?? '',
    from: params.from ?? '',
    to: params.to ?? '',
    page: params.page ?? 0,
    size: params.size ?? 20,
  };
  return useQuery({
    queryKey: [...queryKeys.trade.purchaseOrders(tenant), 'list', normalized],
    placeholderData: keepPreviousData,
    queryFn: async (): Promise<PageResponse<PurchaseOrderSummary>> => {
      if (!fixturesEnabled()) {
        return http<PageResponse<PurchaseOrderSummary>>(BASE, {
          query: {
            status: normalized.status || undefined,
            counterpartyId: normalized.counterpartyId || undefined,
            from: normalized.from || undefined,
            to: normalized.to || undefined,
            page: normalized.page,
            size: normalized.size,
          },
        });
      }
      return fixtureResponse(() =>
        pageOf(
          purchaseOrderFixtures
            .all()
            .filter(
              o =>
                (!normalized.status || o.status === normalized.status) &&
                (!normalized.counterpartyId || o.counterpartyId === normalized.counterpartyId) &&
                (!normalized.from || o.orderDate >= normalized.from) &&
                (!normalized.to || o.orderDate <= normalized.to)
            )
            .sort((a, b) => b.orderDate.localeCompare(a.orderDate))
            .map(summaryOf),
          normalized.page,
          normalized.size
        )
      );
    },
  });
}

export function usePurchaseOrderQuery(id: string | null | undefined) {
  const tenant = useTenantId();
  return useQuery({
    enabled: Boolean(id),
    queryKey: [...queryKeys.trade.purchaseOrders(tenant), 'detail', id],
    queryFn: async (): Promise<PurchaseOrder | null> => {
      if (!fixturesEnabled()) return http<PurchaseOrder>(`${BASE}/${encodeURIComponent(id!)}`);
      return fixtureResponse(() => {
        const order = purchaseOrderFixtures.find(o => o.id === id);
        return order ? viewOf(order) : null;
      });
    },
  });
}

// ---------------------------------------------------------------- mutations

export function useSavePurchaseOrder() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async ({ id, ...body }: PurchaseOrderInput & { id?: string }): Promise<PurchaseOrder> => {
      if (!fixturesEnabled()) {
        return http<PurchaseOrder>(id ? `${BASE}/${encodeURIComponent(id)}` : BASE, {
          method: id ? 'PUT' : 'POST',
          body,
        });
      }
      return fixtureResponse(() => viewOf(saveFixture(id, body)));
    },
    onSuccess: () => invalidateTradeOrders(queryClient, tenant),
  });
}

export type PurchaseOrderVerb = 'send' | 'cancel' | 'close';

export function usePurchaseOrderAction(verb: PurchaseOrderVerb) {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<PurchaseOrder> => {
      if (!fixturesEnabled()) return http<PurchaseOrder>(`${BASE}/${encodeURIComponent(id)}/${verb}`, { method: 'POST' });
      return fixtureResponse(() => viewOf(transitionFixture(id, verb)));
    },
    onSuccess: () => invalidateTradeOrders(queryClient, tenant),
  });
}

/** `POST /purchase-orders/{id}/receive` ("Przyjmij"): a PZ draft of what is still to receive; answers its id. */
export function useReceivePurchaseOrder() {
  const queryClient = useQueryClient();
  const tenant = useTenantId();
  return useMutation({
    mutationFn: async (id: string): Promise<{ documentId: string }> => {
      if (!fixturesEnabled()) {
        return http<{ documentId: string }>(`${BASE}/${encodeURIComponent(id)}/receive`, { method: 'POST' });
      }
      return fixtureResponse(() => receiveFixture(id));
    },
    onSuccess: () => invalidateTradeOrders(queryClient, tenant, true),
  });
}

/**
 * `GET /purchase-orders/{id}/pdf` as a download. The request goes through the app's HTTP layer (bearer token, 401
 * refresh), never a bare link; the file is saved under the name the server chose (the order number as fallback).
 * Fixtures have no PDF: a tiny stand-in file is saved.
 */
export function usePurchaseOrderPdf(id: string | null | undefined, number?: string | null) {
  return useMutation({
    mutationFn: async (): Promise<void> => {
      if (!id) return;
      const fallback = `${(number ?? id).replace(/\//g, '-')}.pdf`;
      if (!fixturesEnabled()) {
        const { blob, fileName } = await httpDownload(`${BASE}/${encodeURIComponent(id)}/pdf`, {
          headers: { Accept: 'application/pdf' },
        });
        saveBlob(blob, fileName ?? fallback);
        return;
      }
      await fixtureResponse(null);
      saveBlob(new Blob(['%PDF-1.4\n% demo\n'], { type: 'application/pdf' }), fallback);
    },
  });
}
