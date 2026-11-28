import { describe, expect, it } from 'vitest';

import { isValidGtin, proposalOutcome, searchCatalogFixture, DEMO_PROPOSAL_DRAFT } from '@/api/catalog';
import { bidLinesValue, bidQuantityIssue, counterFinalPrice, counterInRange, marginPct, parseDecimalInput } from '@/api/rfq';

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

describe('bid quantity rules (vault 23 I5)', () => {
  const offer = { moq: 100, multiple: 50 };
  it('qtyOffered ≤ qty and > 0', () => {
    expect(bidQuantityIssue(0, 400, true, offer)).toEqual({ code: 'BID_OFFER_INVALID', kind: 'nonPositive', limit: 400 });
    expect(bidQuantityIssue(450, 400, true, offer)).toEqual({ code: 'BID_OFFER_INVALID', kind: 'overRequested', limit: 400 });
  });
  it('partial quantities off → exactly the requested quantity', () => {
    expect(bidQuantityIssue(350, 400, false, offer)).toEqual({ code: 'PARTIAL_QTY_NOT_ALLOWED', limit: 400 });
    expect(bidQuantityIssue(400, 400, false, offer)).toBeNull();
    // the full quantity below the MOQ still breaks the offer rule
    expect(bidQuantityIssue(40, 40, false, offer)).toEqual({ code: 'OFFER_QTY_RULE', kind: 'belowMoq', moq: 100, multiple: 50 });
  });
  it('the offer MOQ and multiple are respected (OFFER_QTY_RULE)', () => {
    expect(bidQuantityIssue(50, 400, true, offer)).toEqual({ code: 'OFFER_QTY_RULE', kind: 'belowMoq', moq: 100, multiple: 50 });
    expect(bidQuantityIssue(120, 400, true, offer)).toEqual({ code: 'OFFER_QTY_RULE', kind: 'notMultiple', moq: 100, multiple: 50 });
    expect(bidQuantityIssue(150, 400, true, offer)).toBeNull();
  });
  it('an unknown offer or MOQ/multiple of 1 is not checked', () => {
    expect(bidQuantityIssue(7, 400, true, null)).toBeNull();
    expect(bidQuantityIssue(7, 400, true, { moq: 1, multiple: 1 })).toBeNull();
    expect(bidQuantityIssue(7, 400, true, { moq: null, multiple: 0 })).toBeNull();
  });
});
