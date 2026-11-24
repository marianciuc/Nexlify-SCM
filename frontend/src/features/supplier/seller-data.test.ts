import { describe, expect, it } from 'vitest';

import { isValidGtin, proposalOutcome, searchCatalogFixture, DEMO_PROPOSAL_DRAFT } from '@/api/catalog';
import { bidLinesValue, counterFinalPrice, counterInRange, marginPct, parseDecimalInput } from '@/api/rfq';

describe('seller PF-02 math', () => {
  it('reproduces the 13 160,00 zł landed bid (12 776,00 lines + 384,00 delivery)', () => {
    const lines = [
      { unitPrice: '17.00', quantity: 400 },
      { unitPrice: '2.55', quantity: 720 },
      { unitPrice: '4.80', quantity: 600 },
      { unitPrice: '0.42', quantity: 3000 },
    ];
    expect(bidLinesValue(lines)).toBe('12776.00');
  });

  it('uses the substitute price and skips skipped lines', () => {
    const substitute = { offerId: 'x', name: 'Folia 20 µm', sku: 'FS-20-500', reason: 'r', unitPrice: '16.40' };
    expect(bidLinesValue([{ unitPrice: '17.00', quantity: 400, substitute }, { unitPrice: '1.00', quantity: 5, skipped: true }])).toBe('6560.00');
  });

  it('checks the counter answer range and margin', () => {
    const line = { rfqLineId: 'l', name: 'Taśma', myPrice: '2.55', buyerPrice: '2.40', quantity: 720, unitCost: '2.102' };
    expect(counterInRange(line, '2.45')).toBe(true);
    expect(counterInRange(line, '2.60')).toBe(false);
    expect(counterFinalPrice(line, { rfqLineId: 'l', answer: 'ACCEPT' })).toBe('2.40');
    expect(marginPct('2.45', '2.102')).toBe(14.2);
    expect(parseDecimalInput('2,45')).toBe('2.45');
  });
});

describe('seller PF-03 catalog', () => {
  it('validates GTIN check digits', () => {
    expect(isValidGtin('5907712000425')).toBe(true);
    expect(isValidGtin('5907712000420')).toBe(false);
  });

  it('finds similar products for the demo GTIN and an exact match by GTIN', () => {
    const demo = searchCatalogFixture('5907712000425', 'odtłuszczacz ChemPol 10 l');
    expect(demo.exact).toBeNull();
    expect(demo.similar.map((m) => m.similarity)).toEqual([0.78, 0.71]);
    expect(searchCatalogFixture('5907712000418', '').exact?.product.name).toBe('Środek czyszczący ChemPol Pro 5 l');
  });

  it('creates the demo product as provisional (no match ≥ 0,90)', () => {
    expect(proposalOutcome(DEMO_PROPOSAL_DRAFT())).toBe('PROVISIONAL_CREATED');
    expect(proposalOutcome({ ...DEMO_PROPOSAL_DRAFT(), mode: 'offer' })).toBe('AUTO_LINKED');
  });
});
