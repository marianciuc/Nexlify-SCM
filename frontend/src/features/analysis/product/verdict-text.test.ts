import i18n from 'i18next';
import { beforeAll, describe, expect, it } from 'vitest';

import { replenishmentDetailFixture, ROP_PRODUCT_ID } from '@/api/analytics/forecast-fixtures';
import type { ReplenishmentItem } from '@/api/analytics/forecast-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { verdictText } from './verdict-text';

beforeAll(async () => {
  await initTestI18n('pl');
});
const t = i18n.t.bind(i18n);
const base = replenishmentDetailFixture(ROP_PRODUCT_ID).item;
const item = (over: Partial<ReplenishmentItem>): ReplenishmentItem => ({ ...base, unit: 'szt.', ...over });

describe('verdictText', () => {
  it('example14_7', () => {
    expect(verdictText(item({ purchaseVerdict: 'TOO_MUCH', purchased26w: 900, sold26w: 600, coverWeeks: 31 }), 18, t)).toBe(
      'Kupujemy za dużo: kupiono 900 szt., sprzedano 600 szt. (×1,50); zapas na 31 tyg., potrzeba 18',
    );
  });

  it('balancedAndNullCases', () => {
    expect(verdictText(item({ purchaseVerdict: 'BALANCED', purchased26w: 600, sold26w: 600, coverWeeks: 8 }), 18, t)).toBe(
      'Zakupy zgodne ze sprzedażą: kupiono 600 szt., sprzedano 600 szt. (×1,00)',
    );
    expect(verdictText(item({ purchaseVerdict: 'TOO_LITTLE', purchased26w: 300, sold26w: 600, coverWeeks: 0.5 }), 18, t)).toBe(
      'Kupujemy za mało: kupiono 300 szt., sprzedano 600 szt. (×0,50); zapas na 0,5 tyg., potrzeba 18',
    );
    // no verdict, or no numbers behind it: nothing to say
    expect(verdictText(item({ purchaseVerdict: null, purchased26w: 5, sold26w: 5 }), 18, t)).toBeNull();
    expect(verdictText(item({ purchaseVerdict: 'TOO_MUCH', purchased26w: null, sold26w: 600 }), 18, t)).toBeNull();
    expect(verdictText(item({ purchaseVerdict: 'TOO_MUCH', purchased26w: 0, sold26w: 0 }), 18, t)).toBeNull();
    // nothing sold: no ratio (no division by zero), no cover when there is no demand
    const noSales = verdictText(item({ purchaseVerdict: 'TOO_MUCH', purchased26w: 100, sold26w: 0, coverWeeks: null }), null, t)!;
    expect(noSales).toBe('Kupujemy za dużo: kupiono 100 szt., sprzedano 0 szt.; zapas bez sprzedaży');
    expect(noSales).not.toMatch(/NaN|Infinity|undefined/);
  });
});
