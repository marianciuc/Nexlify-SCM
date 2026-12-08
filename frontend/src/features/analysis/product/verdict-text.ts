import type { TFunction } from 'i18next';

import type { ReplenishmentItem } from '@/api/analytics/forecast-types';

import { qty, ratio, weeks } from '../analysis-format';

/**
 * "Kupujemy za dużo / za mało" with its numbers (spec §5.13, §14.7): bought and sold over 26 weeks, their ratio, the
 * cover against the weeks the stock has to last (`needWeeks` = L + R + overstockWeeks). `null` when the API gave no
 * verdict, or no number behind it, or nothing was bought and sold. The ratio is left out when nothing was sold.
 */
export function verdictText(item: ReplenishmentItem, needWeeks: number | null, t: TFunction): string | null {
  const { purchaseVerdict: verdict, purchased26w: bought, sold26w: sold } = item;
  if (!verdict || bought === null || sold === null || (bought === 0 && sold === 0)) return null;
  const head = t(`analysis.product.verdict.${verdict}`);
  const numbers = sold > 0 ? t('analysis.product.verdict.numbers', { bought: qty(bought), sold: qty(sold), unit: item.unit, ratio: ratio(bought / sold) }) : t('analysis.product.verdict.numbersNoSales', { bought: qty(bought), sold: qty(sold), unit: item.unit });
  if (verdict === 'BALANCED') return `${head}: ${numbers}`;
  const cover = item.coverWeeks === null ? t('analysis.product.verdict.coverNone') : t('analysis.product.verdict.cover', { cover: weeks(item.coverWeeks), need: needWeeks === null ? '' : t('analysis.product.verdict.need', { need: weeks(needWeeks) }) });
  return `${head}: ${numbers}; ${cover}`;
}
