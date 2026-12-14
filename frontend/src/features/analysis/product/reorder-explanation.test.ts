import i18n from 'i18next';
import { beforeAll, describe, expect, it } from 'vitest';

import { replenishmentDetailFixture, ROP_PRODUCT_ID } from '@/api/analytics/forecast-fixtures';
import type { CalculationView, LeadTimeView, ReplenishmentItem } from '@/api/analytics/forecast-types';
import { initTestI18n } from '@/components/status/__tests__/test-i18n';

import { explainReorder, methodLabel } from './reorder-explanation';

beforeAll(async () => {
  await initTestI18n('pl');
});

/** Spec §14.4: d 40, σe 12, L 10 days (1,428571 weeks) ± 2 days (0,285714), 95 %, R 2 weeks, available 60, on order 0. */
const calc: CalculationView = {
  z: 1.6449,
  serviceLevel: '0.950',
  leadTimeWeeks: 1.428571,
  sigmaE: 12,
  sigmaESource: 'BACKTEST',
  d: 40,
  sigmaLWeeks: 0.285714,
  dlt: 57.1429,
  safetyStock: 30.1662,
  reorderPoint: 88,
  reviewWeeks: 2,
  orderUpTo: 168,
  position: 60,
};
const lead: LeadTimeView = {
  days: 10,
  sdDays: 2,
  source: 'OBSERVED_PRODUCT',
  observations: Array.from({ length: 6 }, (_, i) => ({ purchaseOrderNumber: `ZZ/${i}`, supplierName: 'Dostawca Rolny', sentOn: '2026-11-03', firstReceiptOn: '2026-11-13', documentNumber: `PZ/${i}`, days: 10 })),
};
const item: ReplenishmentItem = {
  ...replenishmentDetailFixture(ROP_PRODUCT_ID).item,
  unit: 'szt.',
  status: 'ORDER_NOW',
  forecastWeekly: 40,
  wape: 0.18,
  wapeQuality: 'GOOD',
  available: 60,
  onOrder: 0,
  reorderPoint: 88,
  currentRopTotal: 40,
  suggestedQty: 108,
  supplier: { id: 's1', name: 'Dostawca Rolny' },
};
const method = 'wygładzanie wykładnicze, α = 0,2';
const t = i18n.t.bind(i18n);

describe('explainReorder', () => {
  it('example14_4Lines', () => {
    const lines = explainReorder(calc, item, lead, method, t);
    expect(lines).toHaveLength(6);
    expect(lines[0]).toContain('40,0 szt./tydz.');
    expect(lines[0]).toContain('wygładzanie wykładnicze, α = 0,2');
    expect(lines[0]).toContain('błąd 18 % — dobra');
    expect(lines[1]).toContain('10 dni ± 2 (Dostawca Rolny, 6 dostaw)');
    expect(lines[2]).toContain('40,0 × 1,43 tyg. = 57,1 szt.');
    expect(lines[3]).toContain('1,645 × √(1,43 × 12,0² + 40,0² × 0,29²) = 30,2 szt.');
    expect(lines[3]).toContain('poziom obsługi 95 %');
    expect(lines[4]).toContain('Punkt zamówienia: 88 szt. (w magazynach ustawiono: 40)');
    expect(lines[5]).toContain('Dostępne 60 + w drodze 0 = 60 ≤ 88 → Zamów teraz 108 szt. (do poziomu 168 = 88 + 2 tyg. × 40)');
  });

  it('noOrderWhenThePositionIsAboveTheReorderPoint', () => {
    const lines = explainReorder({ ...calc, position: 100 }, { ...item, status: 'OK', available: 100, suggestedQty: 0 }, lead, method, t);
    expect(lines[5]).toContain('Dostępne 100 + w drodze 0 = 100 > 88 → Nie zamawiaj teraz');
    expect(lines[5]).not.toContain('Zamów teraz');
  });

  it('undefinedPiecesAreDashesNeverNaN', () => {
    const lines = explainReorder({ ...calc, sigmaE: null }, { ...item, wape: null, wapeQuality: null, currentRopTotal: null, supplier: null }, { days: 14, sdDays: null, source: 'DEFAULT', observations: [] }, method, t);
    const text = lines.join('\n');
    expect(text).not.toMatch(/NaN|undefined|Infinity/);
    expect(lines[0]).toContain('błąd nieokreślony');
    expect(lines[1]).toContain('14 dni (domyślny');
    expect(lines[3]).toContain('—');
  });

  it('methodLabelHasAlphaOnlyWhenTheMethodHasOne', () => {
    expect(methodLabel(t, 'SES', 0.2)).toBe('wygładzanie wykładnicze, α = 0,2');
    expect(methodLabel(t, 'MA4', null)).toBe('średnia z 4 tygodni');
  });
});
