import { describe, expect, it } from 'vitest';

import { remaining, toInput, validate, type PaymentForm } from './payment-dialog-model';

const base: PaymentForm = {
  direction: 'IN',
  method: 'BANK_TRANSFER',
  purpose: 'COUNTERPARTY',
  date: '2026-12-07',
  registerId: '',
  counterpartyId: 'cp-1',
  partyName: '',
  description: 'Za fakturę',
  bankReference: '',
  splitPayment: false,
  amount: '100.00',
  rows: [],
};
const TODAY = '2026-12-07';

describe('payment-dialog-model', () => {
  it('remainingInGrosze', () => {
    expect(remaining('1000.00', [{ amount: '930.00' }])).toBe('70.00');
    expect(remaining('0.30', [{ amount: '0.10' }, { amount: '0.20' }])).toBe('0.00');
    expect(remaining('1 000,50', [{ amount: '' }, { amount: '0,5' }])).toBe('1000.00');
    expect(remaining('', [])).toBe('0.00');
  });

  it('cashNeedsRegister', () => {
    expect(validate({ ...base, method: 'CASH' }, TODAY).registerId).toBe('registerRequired');
    expect(validate({ ...base, method: 'CASH', registerId: 'reg-1' }, TODAY).registerId).toBeUndefined();
    expect(validate({ ...base, method: 'CARD' }, TODAY).registerId).toBeUndefined();
  });

  it('otherPurposeNeedsDescription', () => {
    const other = { ...base, purpose: 'OTHER' as const, counterpartyId: '', description: ' ' };
    expect(validate(other, TODAY).description).toBe('descriptionRequired');
    expect(validate({ ...other, description: 'Zwrot kaucji' }, TODAY).description).toBeUndefined();
    // a counterparty payment needs a title only when nothing is allocated
    expect(validate({ ...base, description: '' }, TODAY).description).toBe('descriptionRequired');
    expect(validate({ ...base, description: '', rows: [{ targetType: 'SALES_INVOICE', targetId: 'i1', amount: '50.00' }] }, TODAY).description).toBeUndefined();
  });

  it('amountDateAndCounterpartyRules', () => {
    expect(validate({ ...base, amount: '' }, TODAY).amount).toBe('amountRequired');
    expect(validate({ ...base, amount: '0' }, TODAY).amount).toBe('amountRequired');
    expect(validate({ ...base, amount: '12,345' }, TODAY).amount).toBe('amountRequired');
    expect(validate({ ...base, date: '' }, TODAY).date).toBe('dateRequired');
    expect(validate({ ...base, date: '2026-12-08' }, TODAY).date).toBe('dateFuture');
    expect(validate({ ...base, counterpartyId: '' }, TODAY).counterpartyId).toBe('counterpartyRequired');
    expect(validate(base, TODAY)).toEqual({});
  });

  it('allocationRowsMustFitTheAmount', () => {
    const rows = [
      { targetType: 'SALES_INVOICE' as const, targetId: 'i1', amount: '60.00' },
      { targetType: 'SALES_INVOICE' as const, targetId: 'i2', amount: '40.01' },
    ];
    expect(validate({ ...base, rows }, TODAY).rows).toBe('rowsAboveAmount');
    expect(validate({ ...base, rows: [{ ...rows[0]!, amount: 'abc' }] }, TODAY).rows).toBe('rowInvalid');
    expect(validate({ ...base, rows: [rows[0]!] }, TODAY).rows).toBeUndefined();
    // an empty row is simply not sent
    expect(validate({ ...base, rows: [{ ...rows[0]!, amount: '' }] }, TODAY).rows).toBeUndefined();
  });

  it('toInputOmitsFieldsOfOtherMethods', () => {
    const transfer = toInput({ ...base, registerId: 'reg-1', bankReference: ' PB-1 ', splitPayment: true, partyName: ' ' });
    expect(transfer).toEqual({
      direction: 'IN',
      method: 'BANK_TRANSFER',
      purpose: 'COUNTERPARTY',
      amount: '100.00',
      date: '2026-12-07',
      counterpartyId: 'cp-1',
      description: 'Za fakturę',
      bankReference: 'PB-1',
      splitPayment: true,
    });
    const cash = toInput({ ...base, method: 'CASH', registerId: 'reg-1', bankReference: 'x', splitPayment: true, amount: '1 230,5' });
    expect(cash.registerId).toBe('reg-1');
    expect(cash.amount).toBe('1230.50');
    expect('bankReference' in cash).toBe(false);
    expect('splitPayment' in cash).toBe(false);
    const other = toInput({ ...base, purpose: 'OTHER', counterpartyId: 'cp-1', partyName: 'Jan', description: 'Kaucja', method: 'CARD', registerId: 'r' });
    expect('counterpartyId' in other).toBe(false);
    expect('registerId' in other).toBe(false);
    expect(other.partyName).toBe('Jan');
  });

  it('cashDateMustBeInTheOpenPeriodOfTheRegister', () => {
    const cash = { ...base, method: 'CASH' as const, registerId: 'reg-1' };
    expect(validate({ ...cash, date: '2026-12-02' }, TODAY, undefined, '2026-12-03').date).toBe('dateClosedPeriod');
    expect(validate({ ...cash, date: '2026-12-03' }, TODAY, undefined, '2026-12-03').date).toBeUndefined();
    // closed through today: no day is valid
    expect(validate(cash, TODAY, undefined, '2026-12-08').date).toBe('periodClosedToday');
    // a transfer is not tied to the register's period
    expect(validate({ ...base, date: '2026-12-02' }, TODAY, undefined, '2026-12-03').date).toBeUndefined();
  });

  it('partyNameIsNeverSentWithACounterparty', () => {
    expect('partyName' in toInput({ ...base, partyName: 'Jan Kowalski' })).toBe(false);
    expect(toInput({ ...base, purpose: 'OTHER', counterpartyId: '', partyName: 'Jan Kowalski' }).partyName).toBe('Jan Kowalski');
  });

  it('toInputSendsOnlyFilledRowsAndTheAcknowledgements', () => {
    const input = toInput(
      { ...base, rows: [{ targetType: 'SALES_INVOICE', targetId: 'i1', amount: '60,00' }, { targetType: 'SALES_INVOICE', targetId: 'i2', amount: '' }] },
      ['CASH_LIMIT']
    );
    expect(input.allocations).toEqual([{ targetType: 'SALES_INVOICE', targetId: 'i1', amount: '60.00' }]);
    expect(input.acknowledgedWarnings).toEqual(['CASH_LIMIT']);
    expect('allocations' in toInput(base)).toBe(false);
    expect('acknowledgedWarnings' in toInput(base)).toBe(false);
  });
});
