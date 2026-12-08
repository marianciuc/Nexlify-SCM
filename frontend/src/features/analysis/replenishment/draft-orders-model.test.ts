import { describe, expect, it } from 'vitest';

import type { ReplenishmentItem } from '@/api/analytics/forecast-types';

import { groupDrafts, toPurchaseOrderInput } from './draft-orders-model';

const item = (over: Partial<ReplenishmentItem>): ReplenishmentItem => ({
  productId: 'p1', sku: 'S1', name: 'Produkt', unit: 'szt.', status: 'ORDER_NOW', demandClass: 'SMOOTH', method: 'SES',
  velocity4w: 1, velocity13w: 1, forecastWeekly: 1, wape: 0.2, wapeReason: null, wapeQuality: 'GOOD', leadTimeDays: 10,
  leadTimeSource: 'OBSERVED_PRODUCT', safetyStock: 1, reorderPoint: 10, currentRopTotal: 5, available: 1, onOrder: 0,
  suggestedQty: 20, coverWeeks: 1, excessQty: null, excessValue: null, purchaseVerdict: null, purchased26w: null,
  sold26w: null, supplier: { id: 's-a', name: 'Dostawca A' }, warehouseId: 'w-1', ...over,
});

const TODAY = '2026-12-08';

describe('groupDrafts', () => {
  it('groupsBySupplierAndWarehouse', () => {
    const { groups, withoutSupplier, withoutWarehouse } = groupDrafts(
      [
        item({ productId: 'p1' }),
        item({ productId: 'p2', suggestedQty: 5 }),
        item({ productId: 'p3', warehouseId: 'w-2' }),
        item({ productId: 'p4', supplier: { id: 's-b', name: 'Dostawca B' } }),
        item({ productId: 'p5', supplier: null }),
        item({ productId: 'p6', warehouseId: null }),
      ],
      TODAY,
    );
    expect(groups.map((g) => [g.supplierId, g.warehouseId, g.lines.map((l) => l.productId)])).toEqual([
      ['s-a', 'w-1', ['p1', 'p2']],
      ['s-a', 'w-2', ['p3']],
      ['s-b', 'w-1', ['p4']],
    ]);
    expect(groups[0]).toMatchObject({ supplierName: 'Dostawca A' });
    expect(groups[0]!.lines[1]).toEqual({ productId: 'p2', quantity: 5 });
    expect(withoutSupplier.map((i) => i.productId)).toEqual(['p5']);
    expect(withoutWarehouse.map((i) => i.productId)).toEqual(['p6']);
  });

  it('skipsZeroSuggested', () => {
    const { groups, withoutSupplier, withoutWarehouse } = groupDrafts(
      [item({ suggestedQty: 0 }), item({ suggestedQty: null }), item({ suggestedQty: 0, supplier: null })],
      TODAY,
    );
    expect(groups).toEqual([]);
    expect(withoutSupplier).toEqual([]);
    expect(withoutWarehouse).toEqual([]);
  });

  it('noteAndExpectedDate', () => {
    const { groups } = groupDrafts([item({ leadTimeDays: 10 }), item({ productId: 'p2', leadTimeDays: 9.2 })], TODAY);
    expect(groups[0]!.expectedDate).toBe('2026-12-18');
    const input = toPurchaseOrderInput(groups[0]!, TODAY, '2026-12-08T02:30:00Z');
    expect(input.note).toBe('Utworzone z rekomendacji prognozy z 08.12.2026');
    expect(input.expectedDate).toBe('2026-12-18');
    expect(input.orderDate).toBe(TODAY);
    expect(input.counterpartyId).toBe('s-a');
    expect(input.warehouseId).toBe('w-1');
  });

  it('fractionalLeadTimeRoundsUpAndMaxOfGroupWins', () => {
    const { groups } = groupDrafts([item({ leadTimeDays: 3 }), item({ productId: 'p2', leadTimeDays: 7.2 })], TODAY);
    expect(groups[0]!.expectedDate).toBe('2026-12-16');
  });

  it('noLeadTimeLeavesExpectedDateEmpty', () => {
    const { groups } = groupDrafts([item({ leadTimeDays: null })], TODAY);
    expect(groups[0]!.expectedDate).toBeNull();
  });

  it('netPriceOmitted', () => {
    const { groups } = groupDrafts([item({})], TODAY);
    const input = toPurchaseOrderInput(groups[0]!, TODAY, '2026-12-08');
    expect(input.lines).toEqual([{ productId: 'p1', unit: 'szt.', quantity: 20 }]);
    expect('netPrice' in input.lines[0]!).toBe(false);
  });
});
