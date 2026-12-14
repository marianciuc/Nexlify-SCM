import { fireEvent, render, screen } from '@testing-library/react';
import * as React from 'react';
import { describe, expect, it } from 'vitest';

import { lineMoney, roundMoney } from '@/api/trade';

import { padPrice, priceText, PriceInput } from '../price-text';
import { isShort, lineFromServer, lineValue } from '../sales/order-model';

describe('lineMoney (integer grosze, HALF_EVEN)', () => {
  it('rounds a tie to the even grosz, like the server', () => {
    expect(lineMoney(0.335, 3).net).toBe(1); // 1.005 -> 1.00 (half up would give 1.01)
    expect(lineMoney(0.345, 3).net).toBe(1.04); // 1.035 -> 1.04
    expect(lineMoney(0.335, 7).net).toBe(2.34); // 2.345 -> 2.34
  });

  it('applies the discount once and the VAT on the rounded net', () => {
    expect(lineMoney(100, 2, 10, 23)).toEqual({ net: 180, vat: 41.4, gross: 221.4 });
    expect(lineMoney(0.5, 1, 0, 23)).toEqual({ net: 0.5, vat: 0.12, gross: 0.62 }); // 0.115 -> 0.12 (the 1 is odd)
    expect(lineMoney(0.1, 1, 0, 23)).toEqual({ net: 0.1, vat: 0.02, gross: 0.12 }); // 0.023 -> 0.02
  });

  it('the fixture rounding of a sum is HALF_EVEN as well', () => {
    expect(roundMoney(1.005)).toBe(1);
    expect(roundMoney(1.015)).toBe(1.02);
    expect(roundMoney(2.675)).toBe(2.68);
  });
});

const server = (extra: Record<string, unknown> = {}) =>
  lineFromServer({
    id: 'l1', lineNo: 1, productId: 'p', sku: 'S', name: 'N', unit: 'szt', quantity: 3, baseQuantity: 3, issuedBase: 0, invoicedBase: 0,
    netPrice: 0.335, discountPct: 0, priceSource: 'BASE', vatRate: '23', lineNet: 1, lineVat: 0.23, lineGross: 1.23,
    availableNow: 10, availableAfterOtherOrders: 1, shortage: true, ...extra,
  });

describe('line values and shortage of a saved line', () => {
  it('uses the server money while the line is unchanged, an estimate once it is edited', () => {
    const saved = server();
    expect(lineValue(saved)).toEqual({ net: 1, vat: 0.23, gross: 1.23, estimate: false });
    const edited = { ...saved, quantity: '4' };
    expect(lineValue(edited)).toMatchObject({ net: 1.34, estimate: true });
    expect(lineValue({ ...edited, quantity: '3' })).toMatchObject({ estimate: false }); // back to what the server has
  });

  it('takes the shortage flag of the server for an unedited line, and recomputes after an edit', () => {
    // the server sums the product over all lines: this line alone (3 <= 5) would not be short, the flag says it is
    const saved = server({ availableAfterOtherOrders: 5 });
    expect(isShort(saved)).toBe(true);
    expect(isShort({ ...saved, quantity: '2' })).toBe(false); // edited: 2 <= 5
    expect(isShort({ ...saved, quantity: '9' })).toBe(true);
  });
});

describe('net price text', () => {
  it('has at least two and at most four decimals', () => {
    expect(priceText(24.7)).toBe('24,70');
    expect(priceText(18.05)).toBe('18,05');
    expect(priceText(12.4375)).toBe('12,4375');
    expect(priceText(21)).toBe('21,00');
    expect(priceText(0.335)).toBe('0,335');
    expect(padPrice('21')).toBe('21,00');
    expect(padPrice('19,5')).toBe('19,50');
    expect(padPrice('12,4375')).toBe('12,4375');
    expect(padPrice('abc')).toBe('abc');
    expect(padPrice('')).toBe('');
  });

  it('PriceInput pads a typed price when it is left, not while typing', () => {
    function Harness() {
      const [value, setValue] = React.useState('');
      return <PriceInput aria-label='cena' value={value} onValueChange={setValue} />;
    }
    render(<Harness />);
    const input = screen.getByRole('textbox', { name: 'cena' }) as HTMLInputElement;
    fireEvent.change(input, { target: { value: '21' } });
    expect(input.value).toBe('21');
    fireEvent.blur(input);
    expect(input.value).toBe('21,00');
  });
});
