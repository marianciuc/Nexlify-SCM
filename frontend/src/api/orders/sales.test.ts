import { beforeEach, describe, expect, it } from 'vitest';

import { applyMarkup, contractStatus, marginPct, minPriceFor, ruleFor } from '@/api/catalog/seller-pricing-math';
import { resetAllFixtures } from '@/api/fixture-store';

import { createOrders, DELIVERY_LOCATIONS, purchaseOrdersFixtures } from './purchase-fixtures';
import { allSalesOrders, CURRENT_SELLER_ID, profitOf, updateSalesOrder } from './sales-fixtures';

describe('W3-seller sales projection', () => {
  beforeEach(() => resetAllFixtures());

  it('shows a buyer checkout to ChemPol in the seller list (shared order store)', () => {
    const [order] = createOrders('grp-test', DELIVERY_LOCATIONS[0]!, [
      {
        sellerId: CURRENT_SELLER_ID,
        lines: [
          { offerId: 'folia-stretch-23--seller-chempol', quantity: 400 },
          { offerId: 'srodek-chempol-pro-5l--seller-chempol', quantity: 120 },
        ],
        window: { start: new Date().toISOString(), end: new Date().toISOString() },
        deliveryNet: '80.00',
      },
    ]);
    const sales = allSalesOrders().find((o) => o.id === order!.id);
    expect(sales?.stage).toBe('new');
    expect(sales?.buyer.name).toBe('Hurtownia Bracia Nowak');
    expect(allSalesOrders().every((o) => o.seller.id === CURRENT_SELLER_ID)).toBe(true);
  });

  it('computes the Figma SCR-223 profit (FEFO batches, PZK correction, 4 % commission)', () => {
    const [order] = createOrders('grp-test', DELIVERY_LOCATIONS[0]!, [
      {
        sellerId: CURRENT_SELLER_ID,
        lines: [
          { offerId: 'folia-stretch-23--seller-chempol', quantity: 400 },
          { offerId: 'srodek-chempol-pro-5l--seller-chempol', quantity: 120 },
        ],
        window: { start: new Date().toISOString(), end: new Date().toISOString() },
        deliveryNet: '80.00',
      },
    ]);
    const profit = profitOf(allSalesOrders().find((o) => o.id === order!.id)!);
    expect(profit.revenue).toBe('11500.00');
    expect(profit.cogs).toBe('8714.40');
    expect(profit.commission).toBe('460.00');
    expect(profit.profit).toBe('2325.60');
    expect(profit.marginPct).toBe(20.2);
    expect(profit.marginBeforeAdjustmentPct).toBe(20.6);
    expect(profit.rows.map((r) => `${r.batch}:${r.quantity}`)).toEqual(['F-2611-07:400', 'C-2610-22:72', 'C-2611-03:48']);
  });

  it('writes seller actions to the buyer order', () => {
    const id = 'ZAM/2026/11/0139';
    updateSalesOrder(id, (o) => ({ ...o, status: 'CANCELLED' }));
    expect(purchaseOrdersFixtures.find((o) => o.id === id)?.status).toBe('CANCELLED');
  });
});

describe('W3-seller pricing math (note 35)', () => {
  it('margin, minimum price and markup rounding', () => {
    expect(marginPct('18.50', '14.80')).toBe(20);
    expect(minPriceFor('2.05')).toBe('2.16');
    expect(applyMarkup('14.80', 25, '0.10')).toBe('18.50');
    expect(applyMarkup('2.05', 20, '0.05')).toBe('2.45');
  });

  it('picks product > category > default rule and derives contract status', () => {
    const rules = [
      { id: 'all', scope: 'all' as const, target: null, markupPct: 20, minMarginPct: 5, rounding: '0.05' as const, exampleCost: '1' },
      { id: 'chem', scope: 'category' as const, target: 'Chemia', markupPct: 25, minMarginPct: 8, rounding: '0.10' as const, exampleCost: '1' },
    ];
    expect(ruleFor({ id: 'x', category: 'Chemia › Środki' }, rules)?.id).toBe('chem');
    expect(ruleFor({ id: 'x', category: 'Opakowania' }, rules)?.id).toBe('all');
    expect(contractStatus({ validFrom: '2026-12-01', validTo: '2027-02-28', ended: false }, '2026-11-25')).toBe('SCHEDULED');
    expect(contractStatus({ validFrom: '2026-11-01', validTo: '2027-03-31', ended: true }, '2026-11-25')).toBe('ENDED');
  });
});
