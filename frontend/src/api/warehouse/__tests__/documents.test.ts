import { afterEach, describe, expect, it, vi } from 'vitest';

import { batchFixtures } from '../batches';
import {
  allocateGrosze,
  correctionEffect,
  DEMO_INPUTS,
  documentFixtures,
  documentTotals,
  priceLines,
  restoreEnteredUnits,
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

  it('values a line typed in an additional unit exactly (5 opak. at 10,00, 12 pcs each = 50,00, not 60 x 0,83)', () => {
    const line = {
      ...DEMO_INPUTS.PZ.lines[0]!,
      quantity: 60,
      price: '0.8333',
      enteredQuantity: 5,
      enteredUnit: 'opak',
      enteredUnitLabel: 'opak.',
      enteredPrice: '10.00',
    };
    expect(documentTotals([line], [])).toMatchObject({ goods: '50.00', total: '50.00' });
    expect(priceLines([line], [])[0]).toMatchObject({ value: '50.00', unitCost: '0.83' });
  });

  describe('restoreEnteredUnits (reopened draft)', () => {
    afterEach(() => vi.unstubAllGlobals());

    it('rebuilds the entered fields of a line saved in an additional unit', async () => {
      const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'content-type': 'application/json' } });
      vi.stubGlobal(
        'fetch',
        vi.fn(async (input: RequestInfo | URL) =>
          String(input).endsWith('/units')
            ? json([{ unitCode: 'opak', label: 'opak.', factor: 12, gtin: null }])
            : json({ id: 'p1', baseUnit: 'szt', baseUnitLabel: 'szt.' })
        )
      );
      const saved = { ...DEMO_INPUTS.PZ.lines[0]!, productId: 'p1', unit: 'opak', quantity: 5, price: '10.00' };
      const base = { ...DEMO_INPUTS.PZ.lines[1]!, productId: 'p1', unit: 'szt.', quantity: 3, price: '1.50' };
      const [a, b] = await restoreEnteredUnits([saved, base]);
      expect(a).toMatchObject({
        unit: 'szt.',
        quantity: 60,
        price: '0.8333',
        enteredQuantity: 5,
        enteredUnit: 'opak',
        enteredUnitLabel: 'opak.',
        enteredPrice: '10.00',
      });
      expect(b).toBe(base);
    });
  });
});
