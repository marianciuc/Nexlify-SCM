import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { renderHook } from '@testing-library/react';
import * as React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

import { resetAllFixtures } from '@/api/fixture-store';

import { documentFixtures } from './documents';
import { productFixtures, useSaveProductMutation } from './products';

vi.mock('@/api/fixtures-mode', () => ({ fixturesEnabled: () => true }));

/** `StockDocLineView` (backend DocumentDtos) plus `productId`, which the backend adds under that name. */
const LINE_VIEW_FIELDS = [
  'id',
  'productId',
  'productName',
  'shortName',
  'gtin',
  'unit',
  'batchNo',
  'expiresAt',
  'quantity',
  'price',
  'weightKgPerUnit',
  'allocated',
  'unitCost',
  'value',
  'enteredQuantity',
  'enteredUnit',
  'enteredUnitLabel',
  'enteredPrice',
];

beforeEach(resetAllFixtures);

describe('fixtures mirror the backend', () => {
  it('document line fixtures carry only the fields of StockDocLineView (plus the demo-only issuedSeed)', () => {
    const lines = documentFixtures.all().flatMap(d => d.lines);
    expect(lines.length).toBeGreaterThan(0);
    for (const line of lines) {
      const defined = Object.entries(line)
        .filter(([, value]) => value !== undefined)
        .map(([key]) => key);
      expect(
        defined.filter(key => !LINE_VIEW_FIELDS.includes(key) && key !== 'issuedSeed')
      ).toEqual([]);
    }
  });

  it('seeded products follow ProductService: text columns are "" not null, weights are numbers, shelf days default 7', () => {
    for (const p of productFixtures.all()) {
      expect([p.groupName, p.brand, p.dimensionsMm]).toEqual(['', '', '']);
      expect(typeof p.weightKg).toBe('number');
      expect(p.minShelfDays).toBe(7);
    }
  });

  it('a product saved with nothing optional gets the backend defaults (7 days, weight 0, "" texts, no category)', async () => {
    const client = new QueryClient();
    const { result } = renderHook(() => useSaveProductMutation(), {
      wrapper: ({ children }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    const saved = await result.current.mutateAsync({ sku: 'x-1', name: 'Minimal' });
    expect(saved).toMatchObject({
      sku: 'x-1', // trimmed, not upper-cased: the backend does not change the case
      minShelfDays: 7,
      weightKg: 0,
      grossWeightKg: 0,
      groupName: '',
      brand: '',
      dimensionsMm: '',
      categoryId: null,
      gtin: null,
      baseUnit: 'szt',
      vatRate: '23',
      batchPolicy: 'FEFO',
    });
  });

  it('PUT is a full replace: a null category clears it, an unknown one is rejected', async () => {
    const client = new QueryClient();
    const { result } = renderHook(() => useSaveProductMutation(), {
      wrapper: ({ children }) => (
        <QueryClientProvider client={client}>{children}</QueryClientProvider>
      ),
    });
    const folia = productFixtures.find(p => p.id === 'prd-folia')!;
    expect(folia.categoryId).toBe('cat-pack-film');
    await expect(
      result.current.mutateAsync({
        id: folia.id,
        sku: folia.sku,
        name: folia.name,
        categoryId: 'nope',
      })
    ).rejects.toMatchObject({ code: 'CATALOG_CATEGORY_UNKNOWN' });
    const cleared = await result.current.mutateAsync({
      id: folia.id,
      sku: folia.sku,
      name: folia.name,
    });
    expect(cleared.categoryId).toBeNull();
  });
});
