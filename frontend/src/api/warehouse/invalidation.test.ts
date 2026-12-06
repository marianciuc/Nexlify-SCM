import { QueryClient } from '@tanstack/react-query';
import { describe, expect, it } from 'vitest';

import { queryKeys } from '@/api/query-keys';

import { invalidateLocationScreens } from './locations';
import { invalidateProductScreens } from './products';

const TENANT = 'cmp-nowak' as Parameters<typeof queryKeys.warehouse.stock>[0];

/** A client holding one fresh query per key; returns which of them got invalidated by `act`. */
async function invalidatedBy(
  keys: Record<string, readonly unknown[]>,
  act: (client: QueryClient) => Promise<unknown>
) {
  const client = new QueryClient();
  Object.values(keys).forEach(key => client.setQueryData([...key, 'x'], 1));
  await act(client);
  return Object.entries(keys)
    .filter(
      ([, key]) => client.getQueryCache().find({ queryKey: [...key, 'x'] })?.state.isInvalidated
    )
    .map(([name]) => name);
}

const ALL = {
  products: queryKeys.warehouse.products(TENANT),
  stock: queryKeys.warehouse.stock(TENANT),
  batches: queryKeys.warehouse.batches(TENANT),
  documents: queryKeys.warehouse.documents(TENANT),
  stocktakes: queryKeys.warehouse.stocktakes(TENANT),
  warehouses: queryKeys.warehouse.warehouses(TENANT),
  locations: queryKeys.warehouse.locations(TENANT, 'SZC1'),
  transfers: queryKeys.warehouse.transfers(TENANT),
};

describe('cache invalidation', () => {
  it('a zone or location change refreshes the locations and the warehouses list (its zones text)', async () => {
    expect(await invalidatedBy(ALL, client => invalidateLocationScreens(client, TENANT))).toEqual([
      'warehouses',
      'locations',
    ]);
  });

  it('a renamed or archived product refreshes every screen that prints its name, and nothing else', async () => {
    expect(await invalidatedBy(ALL, client => invalidateProductScreens(client, TENANT))).toEqual([
      'products',
      'stock',
      'batches',
      'documents',
      'stocktakes',
    ]);
  });
});
