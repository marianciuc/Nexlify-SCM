import { beforeEach, describe, expect, it } from 'vitest';

import { masterProductsFixtures } from '@/api/catalog/offers-fixtures';
import { nearestAllowedQuantity, quantityAllowed, unitPriceFor } from '@/api/catalog/offers-pricing';
import { resetAllFixtures } from '@/api/fixture-store';

import { advanceOrder, applyPayment, buildCheckoutQuote, createOrders, DELIVERY_LOCATIONS, purchaseOrdersFixtures } from './purchase-fixtures';

const LINES = [
  { offerId: 'folia-stretch-23--seller-chempol', quantity: 400 },
  { offerId: 'srodek-chempol-pro-5l--seller-chempol', quantity: 120 },
  { offerId: 'tasma-pakowa-48--seller-pakserwis', quantity: 360 },
];

describe('PF-01 purchase fixtures', () => {
  beforeEach(() => resetAllFixtures());

  it('resolves tier prices and the MOQ grid (DLG-101)', () => {
    const offer = masterProductsFixtures.find((p) => p.id === 'folia-stretch-23')!.offers[0]!;
    expect(unitPriceFor(offer, 400)).toBe('17.20');
    expect(unitPriceFor(offer, 199)).toBe('23.40');
    expect(quantityAllowed(offer, 400)).toBe(true);
    expect(quantityAllowed(offer, 410)).toBe(false);
    expect(nearestAllowedQuantity(offer, 410)).toBe(400);
  });

  it('quotes checkout totals to the grosz (Figma SCR-105)', () => {
    const quote = buildCheckoutQuote(LINES);
    expect(quote.goodsNet).toBe('12400.00');
    expect(quote.deliveryNet).toBe('144.00');
    expect(quote.vat).toBe('2885.12');
    expect(quote.totalGross).toBe('15429.12');
  });

  it('pays, advances and completes an order', () => {
    const quote = buildCheckoutQuote(LINES);
    const [chempol] = createOrders(
      'g1',
      DELIVERY_LOCATIONS[0]!,
      quote.quotes.map((q) => ({
        sellerId: q.sellerId,
        lines: LINES.filter((l) => l.offerId.endsWith(q.sellerId)),
        window: { start: q.windows[0]!.start, end: q.windows[0]!.end },
        deliveryNet: q.price,
      }))
    );
    expect(chempol!.number).toBe('ZAM/2026/11/0142');
    expect(chempol!.totalGross).toBe('14243.40');
    expect(applyPayment(chempol!.id, chempol!.totalGross)!.status).toBe('PAID');
    advanceOrder(chempol!.id);
    advanceOrder(chempol!.id);
    const delivered = advanceOrder(chempol!.id)!;
    expect(delivered.status).toBe('DELIVERED');
    expect(delivered.pod).toBeDefined();
    expect(purchaseOrdersFixtures.find((o) => o.id === chempol!.id)!.invoices.every((i) => i.status === 'PAID')).toBe(true);
  });
});
