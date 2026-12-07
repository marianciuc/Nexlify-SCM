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

/** Rounds to 2 decimals HALF_EVEN (as the server does) without the float noise of `x.xx5` values. */
export const money = (value: number): number => {
  const scaled = Number((value * 100).toPrecision(12));
  const floor = Math.floor(scaled);
  const diff = scaled - floor;
  const tie = Math.abs(diff - 0.5) < 1e-9;
  const up = tie ? floor % 2 !== 0 : diff > 0.5;
  return (up ? floor + 1 : floor) / 100;
};

/** A unit price keeps up to 4 decimals. */
export const price4 = (value: number) => Math.round(value * 10_000) / 10_000;

function divHalfEven(numerator: bigint, divisor: bigint): bigint {
  const quotient = numerator / divisor;
  const twice = (numerator % divisor) * 2n;
  if (twice > divisor || (twice === divisor && quotient % 2n !== 0n)) return quotient + 1n;
  return quotient;
}

/**
 * Net, VAT and gross of an order line, in whole grosze with HALF_EVEN rounding: net = price x quantity x (1 - discount),
 * VAT = net x rate. Price has up to 4 decimals, discount and rate up to 2 (exact integer arithmetic, no floats).
 */
export function lineMoney(price: number, quantity: number, discountPct = 0, vatRatePct = 23): { net: number; vat: number; gross: number } {
  const p4 = BigInt(Math.round(price * 10_000));
  const d2 = BigInt(Math.round(discountPct * 100));
  const r2 = BigInt(Math.round(vatRatePct * 100));
  const netGrosze = divHalfEven(p4 * BigInt(Math.round(quantity)) * (10_000n - d2), 1_000_000n);
  const vatGrosze = divHalfEven(netGrosze * r2, 10_000n);
  return { net: Number(netGrosze) / 100, vat: Number(vatGrosze) / 100, gross: Number(netGrosze + vatGrosze) / 100 };
}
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
