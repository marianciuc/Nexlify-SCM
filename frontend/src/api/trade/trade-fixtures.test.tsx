import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook } from '@testing-library/react';
import type { ReactNode } from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';
import { queryKeys } from '@/api/query-keys';

import { invalidateCounterpartyScreens, isValidNip, normalizeNip } from './counterparties';
import {
  REGISTRY_FIXTURES,
  counterpartyFixtures,
  counterpartyPriceFixtures,
  counterpartySummaryFixtures,
  priceListFixtures,
  purchaseOrderFixtures,
  salesOrderFixtures,
} from './fixtures';
import { invalidateTradeOrders } from './orders-common';
import { invalidatePriceScreens } from './pricing';
import { useSalesOrderAction } from './salesOrders';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

beforeEach(resetAllFixtures);

/** Record components of the backend DTOs (`backend/inventory` partner, trade and trade.price packages). */
const BACKEND = {
  CounterpartyView: ['id', 'name', 'shortName', 'nip', 'regon', 'krs', 'street', 'postalCode', 'city', 'country', 'email', 'phone', 'isCustomer', 'isSupplier', 'paymentTermDays', 'discountPct', 'priceListId', 'note', 'status', 'vatStatus', 'registryCheckedAt', 'platformCompanyName', 'createdAt', 'updatedAt'],
  RegistryLookupView: ['result', 'warning', 'mode', 'name', 'street', 'postalCode', 'city', 'regon', 'krs', 'vatStatus', 'alreadyInDirectory', 'existingCounterpartyId'],
  PriceListView: ['id', 'name', 'validFrom', 'validTo', 'active', 'items'],
  PriceItemView: ['productId', 'sku', 'name', 'minQty', 'netPrice'],
  CounterpartyPriceView: ['productId', 'sku', 'name', 'minQty', 'netPrice', 'validFrom', 'validTo'],
  CounterpartySummary: ['counterpartyId', 'openSalesOrders', 'openPurchaseOrders', 'turnoverNet12m', 'lastDocuments', 'lastOrders'],
  DocRef: ['id', 'number', 'type', 'status', 'docDate'],
  OrderRef: ['id', 'number', 'kind', 'status', 'orderDate'],
  SalesOrderView: ['id', 'number', 'status', 'counterpartyId', 'counterpartyName', 'warehouseId', 'warehouseCode', 'orderDate', 'dueDate', 'paymentTermDays', 'customerRef', 'note', 'totalNet', 'totalVat', 'totalGross', 'invoiceStatus', 'advanceGross', 'lines', 'documents', 'delivery'],
  DeliveryView: ['mode', 'street', 'postalCode', 'city', 'lat', 'lng', 'date', 'windowFrom', 'windowTo', 'note', 'status', 'shipmentNumber', 'deliveredAt'],
  SalesLineView: ['id', 'lineNo', 'productId', 'sku', 'name', 'unit', 'quantity', 'baseQuantity', 'issuedBase', 'invoicedBase', 'netPrice', 'discountPct', 'priceSource', 'vatRate', 'lineNet', 'lineVat', 'lineGross', 'unitCost', 'marginPct', 'belowCost', 'availableNow', 'availableAfterOtherOrders', 'shortage'],
  PurchaseOrderView: ['id', 'number', 'status', 'counterpartyId', 'counterpartyName', 'warehouseId', 'warehouseCode', 'orderDate', 'expectedDate', 'supplierRef', 'note', 'totalNet', 'totalVat', 'totalGross', 'lines', 'documents'],
  PurchaseLineView: ['id', 'lineNo', 'productId', 'sku', 'name', 'unit', 'quantity', 'baseQuantity', 'receivedBase', 'overReceivedBase', 'netPrice', 'vatRate', 'lineNet', 'lineVat', 'lineGross'],
  OrderDocRef: ['id', 'number', 'type', 'status'],
};

const keysOf = (value: object) => Object.keys(value).sort();
const expected = (name: keyof typeof BACKEND) => [...BACKEND[name]].sort();

describe('trade fixtures', () => {
  it('fixturesMirrorBackendDtoNames', () => {
    for (const cp of counterpartyFixtures.all()) expect(keysOf(cp), cp.id).toEqual(expected('CounterpartyView'));
    for (const result of Object.values(REGISTRY_FIXTURES)) expect(keysOf(result)).toEqual(expected('RegistryLookupView'));
    for (const list of priceListFixtures.all()) {
      expect(keysOf(list), list.id).toEqual(expected('PriceListView'));
      for (const item of list.items) expect(keysOf(item)).toEqual(expected('PriceItemView'));
    }
    for (const row of counterpartyPriceFixtures.all()) {
      for (const price of row.prices) expect(keysOf(price)).toEqual(expected('CounterpartyPriceView'));
    }
    for (const order of salesOrderFixtures.all()) {
      expect(keysOf(order), order.id).toEqual(expected('SalesOrderView'));
      for (const line of order.lines) expect(keysOf(line), line.id).toEqual(expected('SalesLineView'));
      for (const doc of order.documents) expect(keysOf(doc)).toEqual(expected('OrderDocRef'));
      expect(keysOf(order.delivery), order.id).toEqual(expected('DeliveryView'));
    }
    for (const order of purchaseOrderFixtures.all()) {
      expect(keysOf(order), order.id).toEqual(expected('PurchaseOrderView'));
      for (const line of order.lines) expect(keysOf(line), line.id).toEqual(expected('PurchaseLineView'));
      for (const doc of order.documents) expect(keysOf(doc)).toEqual(expected('OrderDocRef'));
    }
    for (const summary of counterpartySummaryFixtures.all()) {
      expect(keysOf(summary)).toEqual(expected('CounterpartySummary'));
      for (const doc of summary.lastDocuments) expect(keysOf(doc)).toEqual(expected('DocRef'));
      for (const order of summary.lastOrders) expect(keysOf(order)).toEqual(expected('OrderRef'));
    }
  });

  it('the demo NIPs have a valid checksum, the invalid one does not', () => {
    for (const nip of Object.keys(REGISTRY_FIXTURES)) expect(isValidNip(nip), nip).toBe(true);
    expect(isValidNip('5260250275')).toBe(false);
    expect(normalizeNip('PL 526-025-02-74')).toBe('5260250274');
  });
});

const TENANT = 'cmp-nowak' as Parameters<typeof queryKeys.trade.counterparties>[0];

async function invalidatedBy(keys: Record<string, readonly unknown[]>, act: (client: QueryClient) => Promise<unknown>) {
  const client = new QueryClient();
  Object.values(keys).forEach(key => client.setQueryData([...key, 'x'], 1));
  await act(client);
  return Object.entries(keys)
    .filter(([, key]) => client.getQueryCache().find({ queryKey: [...key, 'x'] })?.state.isInvalidated)
    .map(([name]) => name);
}

const ALL = {
  counterparties: queryKeys.trade.counterparties(TENANT),
  priceLists: queryKeys.trade.priceLists(TENANT),
  counterpartyPrices: queryKeys.trade.counterpartyPrices(TENANT),
  salesOrders: queryKeys.trade.salesOrders(TENANT),
  purchaseOrders: queryKeys.trade.purchaseOrders(TENANT),
  reports: queryKeys.trade.reports(TENANT),
  documents: queryKeys.warehouse.documents(TENANT),
  products: queryKeys.warehouse.products(TENANT),
};

describe('trade cache invalidation', () => {
  it('a counterparty change refreshes counterparties, the orders and documents that print its name', async () => {
    expect(await invalidatedBy(ALL, client => invalidateCounterpartyScreens(client, TENANT))).toEqual([
      'counterparties',
      'salesOrders',
      'purchaseOrders',
      'documents',
    ]);
  });

  it('an order action refreshes both order lists, counterparty summaries and reports; issue / receive also documents and products', async () => {
    expect(await invalidatedBy(ALL, client => invalidateTradeOrders(client, TENANT))).toEqual([
      'counterparties',
      'salesOrders',
      'purchaseOrders',
      'reports',
    ]);
    expect(await invalidatedBy(ALL, client => invalidateTradeOrders(client, TENANT, true))).toEqual([
      'counterparties',
      'salesOrders',
      'purchaseOrders',
      'reports',
      'documents',
      'products',
    ]);
  });

  it('a price list change refreshes lists, individual prices and counterparties (their price list name)', async () => {
    expect(await invalidatedBy(ALL, client => invalidatePriceScreens(client, TENANT))).toEqual([
      'counterparties',
      'priceLists',
      'counterpartyPrices',
    ]);
  });

  it('every trade key is prefixed with trade and the tenant', () => {
    for (const [name, key] of Object.entries(ALL)) {
      if (name === 'documents' || name === 'products') continue;
      expect(key.slice(0, 2), name).toEqual(['trade', TENANT]);
    }
  });
});

describe('sales order cancel fixture', () => {
  /** Runs the cancel mutation of the fixture backend for {@code id}; the hook is unmounted afterwards. */
  async function cancel(id: string) {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } });
    function Provider({ children }: { children: ReactNode }) {
      return <QueryClientProvider client={client}>{children}</QueryClientProvider>;
    }
    const { result, unmount } = renderHook(() => useSalesOrderAction('cancel'), { wrapper: Provider });
    const mutation = result.current;
    try {
      return await mutation.mutateAsync(id);
    } finally {
      unmount();
    }
  }

  it('an order with live advances is refused with 409 SALES_ORDER_HAS_ADVANCES, as the backend does', async () => {
    salesOrderFixtures.update(o => o.id === 'so-1', o => ({ ...o, advanceGross: 300 }));

    await expect(cancel('so-1')).rejects.toMatchObject({ status: 409, code: 'SALES_ORDER_HAS_ADVANCES' });

    expect(salesOrderFixtures.find(o => o.id === 'so-1')?.status).toBe('CONFIRMED');
  });

  it('an order whose advances are back at zero is cancelled', async () => {
    salesOrderFixtures.update(o => o.id === 'so-1', o => ({ ...o, advanceGross: 0 }));

    await cancel('so-1');

    expect(salesOrderFixtures.find(o => o.id === 'so-1')?.status).toBe('CANCELLED');
  });
});
