import { describe, expect, it } from 'vitest';

import type { StockDocLineInput } from '@/api/warehouse/documents';

import { splitOff } from './form-model';

const SOURCE = {
  id: 'l1',
  productId: 'prd-folia',
  productName: 'Folia stretch 23 µm',
  shortName: 'Folia stretch',
  unit: 'szt.',
  batchNo: 'FOL-2611-A',
  expiresAt: '2027-06-30',
  quantity: 30,
  price: '17.50',
  weightKgPerUnit: 2.4,
  orderLineId: 'ol-7',
  allocated: 12,
  unitCost: 17.5,
  value: 525,
  linkedLineId: 'l9',
  reason: 'STOCKTAKE_MIXUP',
} as StockDocLineInput;

describe('splitOff (a second batch for one order line)', () => {
  it('copies the product and carries the SAME orderLineId under a new id', () => {
    const next = splitOff(SOURCE);
    expect(next.id).not.toBe(SOURCE.id);
    expect(next.orderLineId).toBe('ol-7');
    expect(next).toMatchObject({ productId: 'prd-folia', unit: 'szt.', price: '17.50', weightKgPerUnit: 2.4 });
  });

  it('starts without batch, expiry, quantity and the money the server computed for the source line', () => {
    const next = splitOff(SOURCE) as StockDocLineInput & Record<string, unknown>;
    expect(next).toMatchObject({ batchNo: '', expiresAt: null, quantity: 0 });
    for (const key of ['allocated', 'unitCost', 'value', 'linkedLineId', 'reason']) expect(next[key], key).toBeUndefined();
  });

  it('two splits get different ids', () => {
    expect(splitOff(SOURCE).id).not.toBe(splitOff(SOURCE).id);
  });
});
