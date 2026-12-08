import type { TFunction } from 'i18next';

import type { CalculationView, ForecastMethod, LeadTimeView, ReplenishmentItem } from '@/api/analytics/forecast-types';
import { formatNumber } from '@/lib/format';

import { DASH, pct, qty } from '../analysis-format';

const NBSP = /\u00a0/g;

/** `0.2` → `0,2`, `1.4286` → `1,43`: fixed decimals so the lines read like the spec's example (§9). */
const fixed = (n: number | null | undefined, decimals: number): string =>
  typeof n === 'number' && Number.isFinite(n) ? formatNumber(n, { minimumFractionDigits: decimals, maximumFractionDigits: decimals }) : DASH;

/** "wygładzanie wykładnicze, α = 0,2" / "średnia z 4 tygodni": the method as a phrase inside a sentence. */
export function methodLabel(t: TFunction, method: ForecastMethod, alpha: number | null | undefined): string {
  const name = t(`analysis.product.explain.method.${method}`);
  return typeof alpha === 'number' && Number.isFinite(alpha) ? `${name}, α = ${formatNumber(alpha, { maximumFractionDigits: 2 })}` : name;
}

/** "95 %", "97,5 %": the service level is stored as a fraction string (`"0.950"`). */
function serviceLevelText(serviceLevel: string): string {
  const n = Number(serviceLevel) * 100;
  return Number.isFinite(n) ? `${formatNumber(n, { maximumFractionDigits: 1 })} %` : DASH;
}

/**
 * The six lines of spec §9 under "Punkt zamówienia" on SCR-A02: forecast and its error, lead time, demand over the
 * lead time, safety stock, reorder point and the recommendation, every number with its substitution. All values come
 * frozen from the run (`calc`), nothing is recomputed here. An undefined value is the dash, never `NaN`.
 * `methodText` is the phrase from `methodLabel`. Spaces are plain (the lines are read and copied as sentences).
 */
export function explainReorder(c: CalculationView, item: ReplenishmentItem, leadTime: LeadTimeView, methodText: string, t: TFunction): string[] {
  const unit = item.unit;
  const e = (key: string, options: Record<string, unknown> = {}) => t(`analysis.product.explain.${key}`, { unit, ...options });

  const error = item.wape === null ? e('errorUndefined') : e('error', { wape: pct(item.wape), quality: item.wapeQuality ? t(`analysis.replenishment.quality.${item.wapeQuality}`) : DASH });
  const forecast = e('forecast', { d: fixed(item.forecastWeekly ?? c.d, 1), method: methodText, error });

  const days = leadTime.days;
  const sd = leadTime.sdDays;
  const observed = leadTime.source === 'OBSERVED_PRODUCT' || leadTime.source === 'OBSERVED_SUPPLIER';
  const dayText = days === null ? DASH : t('analysis.product.explain.days', { count: days, formatted: qty(days) });
  const lead =
    observed && days !== null
      ? e('leadObserved', {
          days: dayText,
          sd: sd === null ? '' : ` ± ${qty(sd)}`,
          supplier: item.supplier?.name ?? DASH,
          receipts: t('analysis.product.explain.receipts', { count: leadTime.observations.length, formatted: qty(leadTime.observations.length) }),
        })
      : e('leadFixed', { days: dayText, source: t(`analysis.replenishment.leadSource.${leadTime.source}`) });

  const dlt = e('dlt', { d: fixed(c.d, 1), l: fixed(c.leadTimeWeeks, 2), dlt: fixed(c.dlt, 1) });

  const sigma = c.sigmaE === null ? DASH : fixed(c.sigmaE, 1);
  const safety = e('safety', {
    level: serviceLevelText(c.serviceLevel),
    z: fixed(c.z, 3),
    l: fixed(c.leadTimeWeeks, 2),
    sigmaE: sigma,
    d: fixed(c.d, 1),
    sigmaL: fixed(c.sigmaLWeeks, 2),
    ss: fixed(c.safetyStock, 1),
    note: c.sigmaESource === 'SALES_SD' ? e('sigmaFromSales') : '',
  });

  const rop = e('rop', { rop: qty(c.reorderPoint), current: qty(item.currentRopTotal) });

  const onOrder = item.onOrder ?? 0;
  const position = qty(c.position);
  const head = e('position', { available: qty(item.available), onOrder: qty(onOrder), position, op: c.position <= c.reorderPoint ? '≤' : '>', rop: qty(c.reorderPoint) });
  let verdict: string;
  if (c.position <= c.reorderPoint && (item.suggestedQty ?? 0) > 0) {
    verdict = e('orderNow', { qty: qty(item.suggestedQty), level: qty(c.orderUpTo), rop: qty(c.reorderPoint), weeks: qty(c.reviewWeeks), d: qty(c.d) });
  } else if (c.position <= c.reorderPoint) {
    verdict = e('noDemand');
  } else {
    verdict = e('noOrder');
  }

  return [forecast, lead, dlt, safety, rop, `${head} → ${verdict}`].map((line) => line.replace(NBSP, ' '));
}
