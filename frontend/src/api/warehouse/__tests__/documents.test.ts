import { describe, expect, it } from 'vitest';

import { batchFixtures } from '../batches';
import {
  allocateGrosze,
  correctionEffect,
  DEMO_INPUTS,
  documentFixtures,
  documentTotals,
  priceLines,
} from '../documents';

describe('stock document costing', () => {
  it('splits a cost to the grosz (largest remainder)', () => {
    const parts = allocateGrosze(33333, [1440, 120]);
    expect(parts.reduce((s, p) => s + p, 0)).toBe(33333);
    expect(allocateGrosze(100, [1, 1, 1])).toEqual([34, 33, 33]);
    expect(allocateGrosze(-100, [1, 1, 1])).toEqual([-34, -33, -33]);
    expect(allocateGrosze(500, [0, 0])).toEqual([0, 0]);
  });

  it('prices the Figma PZ: transport 940,00 zł by weight (SCR-307)', () => {
    const { lines, costs } = DEMO_INPUTS.PZ;
    const priced = priceLines(lines, costs);
    expect(priced.map(l => l.allocated)).toEqual(['601.60', '150.40', '188.00']);
    expect(priced.map(l => l.unitCost)).toEqual(['12.90', '1.59', '3.29']);
    expect(priced.map(l => l.value)).toEqual(['15481.60', '5730.40', '3288.00']);
    expect(documentTotals(lines, costs)).toEqual({
      goods: '23560.00',
      costs: '940.00',
      total: '24500.00',
      difference: '0.00',
    });
  });

  it('splits a PZK between issued orders and stock (SCR-309)', () => {
    const pz = documentFixtures.find(d => d.number === 'PZ/SZC1/2026/11/0042')!;
    const rows = correctionEffect(pz, { costKind: 'TRANSPORT', amount: '180.00', key: 'weight' }, batchFixtures.all());
    expect(rows.map(r => r.correction)).toEqual(['115.20', '28.80', '36.00']);
    expect(rows.map(r => r.newUnitCost)).toEqual(['13.00', '1.60', '3.32']);
    expect(rows[0]).toMatchObject({ issuedPart: '61.44', issuedOrders: 2, stockPart: '53.76' });
    expect(rows[1]).toMatchObject({ issuedPart: '2.88', issuedOrders: 1, stockPart: '25.92' });
    expect(rows[0]!.orders).toContainEqual({ orderNo: 'ZAM/2026/11/0142', amount: '38.40' });
  });
});
