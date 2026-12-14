import { describe, expect, it } from 'vitest';

import { DASH, money, pct, qty, ratio, signedPct, unitPrice, weeks } from './analysis-format';

const NBSP = ' ';

describe('analysis formats', () => {
  it('nullsAreDashAndInfinityIsSymbol', () => {
    expect([qty(null), pct(null), ratio(null), money(null), unitPrice(null), signedPct(null)]).toEqual(Array(6).fill(DASH));
    expect(DASH).toBe('—');
    expect(weeks(null)).toBe('∞');
    // an undefined number from arithmetic never reaches the screen as text
    for (const bad of [Number.NaN, Number.POSITIVE_INFINITY, Number.NEGATIVE_INFINITY]) {
      for (const text of [qty(bad), pct(bad), ratio(bad), signedPct(bad), weeks(bad)]) {
        expect(text).not.toMatch(/NaN|Infinity/);
      }
      expect([qty(bad), pct(bad), ratio(bad), signedPct(bad)]).toEqual(Array(4).fill(DASH));
    }
    expect(money('not a number')).toBe(DASH);
    expect(weeks(Number.POSITIVE_INFINITY)).toBe('∞');
  });

  it('polishNumberFormats', () => {
    expect(pct(0.1834)).toBe(`18${NBSP}%`);
    expect(ratio(1.5)).toBe('×1,50');
    expect(money('3525.00')).toBe(`3${NBSP}525,00${NBSP}zł`);
    expect(signedPct(0.0442)).toBe(`+4,42${NBSP}%`);
    expect(signedPct(-0.1)).toBe(`−10,00${NBSP}%`);
    expect(unitPrice('12.4500')).toBe(`12,4500${NBSP}zł`);
    expect(qty(1234.5)).toBe(`1${NBSP}234,5`);
    expect(qty(108)).toBe('108');
    expect(weeks(31)).toBe('31');
    expect(weeks(1.4286)).toBe('1,4');
  });

  it('zeroIsNotMissing', () => {
    expect(qty(0)).toBe('0');
    expect(pct(0)).toBe(`0${NBSP}%`);
    expect(weeks(0)).toBe('0');
    expect(money('0.00')).toBe(`0,00${NBSP}zł`);
  });
});
