import type { QueryClient } from '@tanstack/react-query';

import { fixtureId } from '@/api/fixture-store';
import { queryKeys } from '@/api/query-keys';
import type { StockDocumentType } from '@/api/warehouse/batches';
import { documentFixtures, type StockDocument } from '@/api/warehouse/documents';
import { currentAccessSubject, can } from '@/lib/access';

import { reject } from './counterparties';
import type { OrderDocRef, PageResponse } from './types';

// Shared by the sales / purchase order hooks: fixture helpers and cache invalidation.

export const MIN_DATE = '2000-01-01';
export const MAX_DATE = '2100-12-31';

export const money = (value: number) => Math.round(value * 100) / 100;
export const norm = (value: string | null | undefined) => (value ?? '').trim();
export const todayIso = () => new Date().toISOString().slice(0, 10);
export const vatOf = (rate: string | null | undefined) => (Number.parseFloat(rate ?? '23') || 0) / 100;

/** What the fixture "server" cuts from an answer for the signed-in role (the live server does the same). */
export const seesPrices = () => can(currentAccessSubject(), 'trade.price.view');
export const seesCost = () => can(currentAccessSubject(), 'stock.viewCost');

export function pageOf<T>(all: T[], page: number, size: number): PageResponse<T> {
  return {
    content: all.slice(page * size, page * size + size),
    page,
    size,
    totalElements: all.length,
    totalPages: Math.max(1, Math.ceil(all.length / size)),
  };
}

export function checkDate(value: string | null | undefined, field: string) {
  if (value && (value < MIN_DATE || value > MAX_DATE)) {
    throw reject(422, 'PRICE_PERIOD_INVALID', `${field} is out of range`, {
      [field]: `${field} must be between ${MIN_DATE} and ${MAX_DATE}`,
    });
  }
}

/** A draft stock document (WZ / PZ) of an order, as the "Wydaj" / "Przyjmij" actions create it. */
export function createFixtureDocument(
  kind: 'SALES' | 'PURCHASE',
  order: { id: string; number: string | null; warehouseCode: string | null; counterpartyName: string }
): OrderDocRef {
  const type: StockDocumentType = kind === 'SALES' ? 'WZ' : 'PZ';
  const id = fixtureId(type.toLowerCase());
  const doc = {
    id,
    number: null,
    type,
    status: 'DRAFT',
    warehouseCode: order.warehouseCode ?? 'SZC1',
    date: todayIso(),
    counterparty: order.counterpartyName,
    orderNo: order.number ?? undefined,
    lines: [],
    costs: [],
    value: '0.00',
    createdBy: 'demo',
    ...(kind === 'SALES' ? { salesOrderId: order.id } : { purchaseOrderId: order.id }),
    tradeOrderNo: order.number,
  } as unknown as StockDocument;
  documentFixtures.upsert(doc, d => d.id);
  return { id, number: null, type, status: 'DRAFT' };
}

type Tenant = Parameters<typeof queryKeys.trade.salesOrders>[0];

/**
 * An order (or its documents) changed: lists and details of both order kinds, the counterparty cards that count open
 * orders, and the reports refetch. `withStock` (issue / receive create a draft document) adds documents and products.
 */
export function invalidateTradeOrders(queryClient: QueryClient, tenant: Tenant, withStock = false) {
  const keys = [
    queryKeys.trade.salesOrders(tenant),
    queryKeys.trade.purchaseOrders(tenant),
    queryKeys.trade.counterparties(tenant),
    queryKeys.trade.reports(tenant),
    ...(withStock ? [queryKeys.warehouse.documents(tenant), queryKeys.warehouse.products(tenant)] : []),
  ];
  return Promise.all(keys.map(queryKey => queryClient.invalidateQueries({ queryKey })));
}
