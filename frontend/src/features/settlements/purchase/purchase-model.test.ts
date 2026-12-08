import { describe, expect, it } from 'vitest';

import { emptyForm, normalizeAmount, validateCorrection, validateInvoice, type PurchaseForm } from './purchase-model';

const TODAY = '2026-12-08';
const valid = (over: Partial<PurchaseForm> = {}): PurchaseForm => ({
  ...emptyForm(), counterpartyId: 'cp-1', number: 'FV/1', issueDate: '2026-11-05', net: '100,00', vat: '23', gross: '123.00', ...over,
});
const keys = (problems: Record<string, { key: string } | undefined>) => Object.fromEntries(Object.entries(problems).map(([field, p]) => [field, p?.key]));

describe('normalizeAmount', () => {
  it('readsPolishAndPlainDecimalsAndRefusesTheRest', () => {
    expect(normalizeAmount('1 230,5', false)).toBe('1230.50');
    expect(normalizeAmount('-246.00', true)).toBe('-246.00');
    expect(normalizeAmount('−246', true)).toBe('-246.00');
    expect(normalizeAmount('-1', false)).toBeNull();
    for (const bad of ['1e3', '0.001', '', '1,2,3', '12345678901234', 'abc']) expect(normalizeAmount(bad, true), bad).toBeNull();
  });
});

describe('validateInvoice', () => {
  it('acceptsAConsistentInvoice', () => {
    expect(validateInvoice(valid(), TODAY, false)).toEqual({});
  });

  it('checksTheSumInGroszeAndTheDates', () => {
    expect(keys(validateInvoice(valid({ gross: '123.01' }), TODAY, false))).toEqual({ gross: 'sumMismatch' });
    expect(keys(validateInvoice(valid({ issueDate: '2026-12-09' }), TODAY, false))).toEqual({ issueDate: 'issueDateRange' });
    expect(keys(validateInvoice(valid({ receivedDate: '2026-11-04' }), TODAY, false))).toEqual({ receivedDate: 'receivedDateRange' });
    expect(keys(validateInvoice(valid({ dueDate: '2026-11-04' }), TODAY, false))).toEqual({ dueDate: 'dueDateRange' });
    expect(keys(validateInvoice(valid({ dueDate: '2027-02-01' }), TODAY, false))).toEqual({});
    expect(keys(validateInvoice(valid({ counterpartyId: '', number: '  ' }), TODAY, false))).toEqual({ counterpartyId: 'supplierRequired', number: 'numberRequired' });
  });

  it('skipsTheAmountsWhenTheyAreLocked', () => {
    expect(validateInvoice(valid({ net: '', vat: '', gross: '' }), TODAY, true)).toEqual({});
  });
});

describe('validateCorrection', () => {
  const form = { number: 'KOR/1', issueDate: '2026-11-25', net: '-200', vat: '-46', gross: '-246', reason: 'Zwrot' };
  it('signedSumInGrosze', () => {
    expect(validateCorrection(form, TODAY, '2026-11-05')).toEqual({});
    expect(keys(validateCorrection({ ...form, gross: '-246.01' }, TODAY, '2026-11-05'))).toEqual({ gross: 'sumMismatch' });
    expect(keys(validateCorrection({ ...form, net: '0', vat: '0', gross: '0' }, TODAY, '2026-11-05'))).toEqual({ gross: 'correctionZero' });
    expect(keys(validateCorrection({ ...form, issueDate: '2026-11-04' }, TODAY, '2026-11-05'))).toEqual({ issueDate: 'correctionDateRange' });
  });
});
