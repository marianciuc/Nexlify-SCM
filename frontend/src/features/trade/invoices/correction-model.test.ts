import { describe, expect, it } from 'vitest';

import type { LineView } from '@/api/billing/direct-invoices-types';

import { afterNetOf, currentLines, previewCorrection, rowChanged, rowErrors, rowOf, type CorrectionRowState } from './correction-model';

/** The vectors of billing `CorrectionMathTest` (same numbers). */
function row(
  before: { q: string; price: string; code: string; net: string; vat?: string },
  after: { q?: string; price?: string; code?: string },
  id = 'l1'
): CorrectionRowState {
  return {
    id,
    beforeQuantity: before.q,
    beforeUnitPriceNet: before.price,
    beforeVatCode: before.code,
    beforeNet: before.net,
    beforeVat: before.vat,
    quantity: after.q ?? before.q,
    unitPriceNet: after.price ?? before.price,
    vatCode: after.code ?? before.code,
  };
}

const rate = (p: ReturnType<typeof previewCorrection>, code: string) => p.perRate.find(r => r.vatCode === code)!;

describe('previewCorrection (CorrectionMathTest vectors)', () => {
  it('returnOfTwoKeepsPriceAndScalesNet', () => {
    const r = row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, { q: '3' });
    expect(afterNetOf(r)).toBe('30.00');
    const p = previewCorrection([r]);
    expect(p.perRate).toEqual([{ vatCode: '23', net: '-20.00', vat: '-4.60', gross: '-24.60' }]);
    expect([p.net, p.vat, p.gross]).toEqual(['-20.00', '-4.60', '-24.60']);
  });

  it('priceErrorRecomputesNet', () => {
    const r = row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, { price: '9.5000' });
    expect(afterNetOf(r)).toBe('47.50');
    expect(rate(previewCorrection([r]), '23')).toMatchObject({ net: '-2.50', vat: '-0.57' }); // 10.93 - 11.50
  });

  it('zeroAllZeroesEveryLine', () => {
    const lines = [
      row({ q: '3', price: '10.0000', code: '23', net: '30.00' }, { q: '0' }, 'a'),
      row({ q: '2', price: '10.0000', code: '23', net: '20.00' }, { q: '0' }, 'b'),
    ];
    expect(lines.map(afterNetOf)).toEqual(['0.00', '0.00']);
    expect(rate(previewCorrection(lines), '23')).toMatchObject({ net: '-50.00', vat: '-11.50' });
  });

  it('secondCorrectionStartsFromStateAfterFirst', () => {
    // the line's current state is 3 pcs / 30.00 (after a first correction); down to 1
    const r = row({ q: '3', price: '10.0000', code: '23', net: '30.00' }, { q: '1' });
    expect(afterNetOf(r)).toBe('10.00');
    expect(rate(previewCorrection([r]), '23').net).toBe('-20.00');
  });

  it('vatCodeChangeMovesAmountBetweenRates', () => {
    const r = row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, { code: '8' });
    expect(afterNetOf(r)).toBe('50.00');
    expect(previewCorrection([r]).perRate).toEqual([
      { vatCode: '23', net: '-50.00', vat: '-11.50', gross: '-61.50' },
      { vatCode: '8', net: '50.00', vat: '4.00', gross: '54.00' },
    ]);
  });

  it('oddGroszLineKeepsItsPenniesAndRatioIsHalfEven', () => {
    expect(afterNetOf(row({ q: '1', price: '3.3367', code: '23', net: '3.34' }, { q: '0' }))).toBe('0.00');
    expect(afterNetOf(row({ q: '1', price: '3.3367', code: '23', net: '3.34' }, { code: '8' }))).toBe('3.34');
    // 3 of 6 from 10.05: 5.025 -> 5.02 (HALF_EVEN)
    expect(afterNetOf(row({ q: '6', price: '1.6750', code: '23', net: '10.05' }, { q: '3' }))).toBe('5.02');
    // price and quantity both change: qty x price
    expect(afterNetOf(row({ q: '6', price: '1.6750', code: '23', net: '10.05' }, { q: '2', price: '2.0050' }))).toBe('4.01');
  });

  it('vatIsTakenOverAllLinesOfTheCodeSoSequentialZeroingsTelescope', () => {
    // A 10.02 + B 10.02 at 23 %: group VAT percentOf(20.04) = 4.61
    const a = row({ q: '1', price: '10.0200', code: '23', net: '10.02' }, { q: '0' }, 'a');
    const b = row({ q: '1', price: '10.0200', code: '23', net: '10.02' }, {}, 'b');
    expect(rate(previewCorrection([a, b]), '23')).toMatchObject({ net: '-10.02', vat: '-2.31' }); // 2.30 - 4.61
    const zeroedA = row({ q: '0', price: '10.0200', code: '23', net: '0.00' }, {}, 'a');
    const zeroB = row({ q: '1', price: '10.0200', code: '23', net: '10.02' }, { q: '0' }, 'b');
    expect(rate(previewCorrection([zeroedA, zeroB]), '23')).toMatchObject({ net: '-10.02', vat: '-2.30' }); // 0 - 2.30
  });

  it('aVatCodeChangeOntoACodeWithOtherUntouchedLinesTakesTheVatOverTheWholeGroup', () => {
    // 8 %: an untouched 10.05 line; the 23 % line of 10.07 moves to 8 %: group 20.12 -> VAT 1.61, before 0.80 -> +0.81
    const untouched = row({ q: '1', price: '10.0500', code: '8', net: '10.05' }, {}, 'u');
    const moved = row({ q: '1', price: '10.0700', code: '23', net: '10.07' }, { code: '8' }, 'm');
    expect(previewCorrection([untouched, moved]).perRate).toEqual([
      { vatCode: '23', net: '-10.07', vat: '-2.32', gross: '-12.39' },
      { vatCode: '8', net: '10.07', vat: '0.81', gross: '10.88' },
    ]);
  });

  it('zwAndNpCarryNoVat', () => {
    const r = row({ q: '2', price: '10.0000', code: 'ZW', net: '20.00' }, { q: '1' });
    expect(rate(previewCorrection([r]), 'ZW')).toMatchObject({ net: '-10.00', vat: '0.00', gross: '-10.00' });
  });

  it('unchangedLineIsNotAChangeAndAZeroedLineStaysUnchanged', () => {
    expect(rowChanged(row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, {}))).toBe(false);
    expect(rowChanged(row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, { price: '10.00' }))).toBe(false);
    expect(rowChanged(row({ q: '0', price: '10.0000', code: '23', net: '0.00' }, { price: '12.0000' }))).toBe(false);
    expect(rowChanged(row({ q: '0', price: '10.0000', code: '23', net: '0.00' }, { code: '8' }))).toBe(false);
    expect(rowChanged(row({ q: '2', price: '10.0000', code: '23', net: '20.00' }, { q: '0' }))).toBe(true);
    expect(previewCorrection([row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, {})]).perRate).toEqual([]);
  });

  it('acceptsACommaAndIgnoresAHalfTypedValue', () => {
    expect(afterNetOf(row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, { q: '2,5' }))).toBe('25.00');
    expect(rowChanged(row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, { q: '2.' }))).toBe(false);
    expect(rowChanged(row({ q: '5', price: '10.0000', code: '23', net: '50.00' }, { q: '' }))).toBe(false);
  });

  it('advancePartTakesTheStoredVatAsBefore', () => {
    // part 694.92 gross = 564.98 net + 129.94 VAT (taken out of the gross, not 23 % of the net)
    const part = { q: '1', price: '564.9800', code: '23', net: '564.98', vat: '129.94' };
    expect(rate(previewCorrection([row(part, { q: '0' })], { advance: true }), '23')).toEqual({
      vatCode: '23', net: '-564.98', vat: '-129.94', gross: '-694.92',
    });
    expect(rate(previewCorrection([row(part, { price: '400.0000' })], { advance: true }), '23')).toEqual({
      vatCode: '23', net: '-164.98', vat: '-37.94', gross: '-202.92',
    });
    expect(previewCorrection([row(part, {})], { advance: true }).perRate).toEqual([]);
  });
});

const line = (over: Partial<LineView>): LineView => ({
  id: 'l1', lineNo: 1, salesOrderLineId: 'sol1', sku: 'A', name: 'A', quantity: '5', unit: 'szt', unitPriceNet: '10.0000',
  vatCode: '23', net: '50.00', vat: '11.50', gross: '61.50', beforeQuantity: null, beforeUnitPriceNet: null,
  beforeVatCode: null, beforeNet: null, correctsLineId: null, ...over,
});

describe('currentLines (folded by correctsLineId, as CorrectionStates)', () => {
  const corrected = (of: string, number: string, over: Partial<LineView>, status: 'ISSUED' | 'CANCELLED' = 'ISSUED') => ({
    number, status, lines: [line({ id: `row-${number}-${of}`, correctsLineId: of, vat: '0.00', ...over })],
  });

  it('isTheInvoiceItselfWithoutCorrections', () => {
    const invoice = { lines: [line({}), line({ id: 'l2', lineNo: 2, salesOrderLineId: 'sol2', name: 'B', net: '20.00' })] };
    expect(currentLines(invoice, []).map(l => [l.id, l.quantity, l.net])).toEqual([['l1', '5', '50.00'], ['l2', '5', '20.00']]);
  });

  it('twoLinesOfTheSameOrderLineAreCorrectedSeparately', () => {
    const invoice = { lines: [line({ id: 'x1', salesOrderLineId: 'sol' }), line({ id: 'x2', lineNo: 2, salesOrderLineId: 'sol', net: '20.00' })] };
    const rows = currentLines(invoice, [corrected('x2', 'FK/1', { quantity: '1', net: '4.00' })]);
    expect(rows.map(r => [r.id, r.quantity, r.net])).toEqual([['x1', '5', '50.00'], ['x2', '1', '4.00']]);
  });

  it('twoAdvancePartsAreCorrectedSeparately', () => {
    const invoice = { lines: [line({ id: 'p1', salesOrderLineId: null, name: 'Zaliczka', vatCode: '23' }), line({ id: 'p2', salesOrderLineId: null, name: 'Zaliczka', vatCode: '8', net: '10.00' })] };
    const rows = currentLines(invoice, [corrected('p2', 'FK/1', { salesOrderLineId: null, name: 'Zaliczka', vatCode: '8', quantity: '0', net: '0.00' })]);
    expect(rows.map(r => [r.id, r.net])).toEqual([['p1', '50.00'], ['p2', '0.00']]);
  });

  it('takesTheLatestLiveCorrectionInIssueOrderAndSkipsACancelledOneInBetween', () => {
    const invoice = { lines: [line({})] };
    const rows = currentLines(invoice, [
      corrected('l1', 'FK/2026/12/00003', { quantity: '2', net: '20.00' }, 'CANCELLED'),
      corrected('l1', 'FK/2026/12/00002', { quantity: '1', net: '10.00' }),
      corrected('l1', 'FK/2026/12/00001', { quantity: '3', net: '30.00' }),
    ]);
    expect(rows[0]).toMatchObject({ id: 'l1', quantity: '1', net: '10.00' });
    // without the cancelled one in between nothing changes; cancelling the latest live one goes back one step
    expect(currentLines(invoice, [corrected('l1', 'FK/2026/12/00001', { quantity: '3', net: '30.00' }), corrected('l1', 'FK/2026/12/00002', { quantity: '1', net: '10.00' }, 'CANCELLED')])[0]).toMatchObject({ quantity: '3' });
  });

  it('aCorrectionThatChangedTheVatCodeMovesTheLineToTheNewCode', () => {
    const invoice = { lines: [line({})] };
    const row = currentLines(invoice, [corrected('l1', 'FK/1', { vatCode: '8', net: '50.00' })])[0]!;
    expect(row).toMatchObject({ id: 'l1', vatCode: '8', net: '50.00' });
    // and the next correction starts from it: before = 8 %, back to 23 % is a change
    const next = rowOf(row, { vatCode: '23' });
    expect(previewCorrection([next]).perRate.map(r => [r.vatCode, r.net])).toEqual([['23', '50.00'], ['8', '-50.00']]);
  });
});

describe('rowErrors', () => {
  it('blocksAQuantityAboveTheCurrentOneAndBadDecimals', () => {
    const r = rowOf({ id: 'l1', name: 'A', sku: null, unit: 'szt', quantity: '5', unitPriceNet: '10.0000', vatCode: '23', net: '50.00', vat: '11.50' });
    expect(rowErrors(r)).toEqual({});
    expect(rowErrors({ ...r, quantity: '5,001' })).toEqual({ quantity: 'quantityAboveCurrent' });
    expect(rowErrors({ ...r, quantity: '1.2345' })).toEqual({ quantity: 'quantityInvalid' });
    expect(rowErrors({ ...r, quantity: '-1' })).toEqual({ quantity: 'quantityInvalid' });
    expect(rowErrors({ ...r, unitPriceNet: '1.23456' })).toEqual({ price: 'priceInvalid' });
    expect(rowErrors({ ...r, unitPriceNet: '1e3' })).toEqual({ price: 'priceInvalid' });
  });
});
