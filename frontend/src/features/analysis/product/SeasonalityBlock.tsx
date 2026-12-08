import { useTranslation } from 'react-i18next';

import type { ReplenishmentDetail } from '@/api/analytics/forecast-types';
import { formatMonthName, formatNumber } from '@/lib/format';

import { Block, Caption } from './Block';
import { IndexBars, YearLines } from './charts';

const MONTHS = [0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11];
/** Strong seasonality = the seasonal model won and max Iₘ ÷ min Iₘ ≥ 1,5 (spec §5.6). */
const STRONG_RATIO = 1.5;

/** "Sezonowość" (Pro): the label, the twelve indices and the years on one axis. */
export function SeasonalityBlock({ detail }: { detail: ReplenishmentDetail }) {
  const { t } = useTranslation();
  const s = detail.seasonality;
  const months = MONTHS.map((m) => formatMonthName(`2026-${String(m + 1).padStart(2, '0')}`, 'short'));
  const label0 = !s || s.strength === 'NONE' ? t('analysis.product.seasonality.NONE', { reason: s?.reason === 'SHORT_HISTORY' ? t('analysis.product.seasonality.shortHistory') : '' }) : t(`analysis.product.seasonality.${s.strength}`);
  const known = (s?.indices ?? []).filter((v): v is number => typeof v === 'number');
  const max = known.length ? Math.max(...known) : null;
  const min = known.length ? Math.min(...known) : null;
  const ratio = max !== null && min !== null && min > 0 ? max / min : null;
  const two = (n: number) => formatNumber(n, { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  const label =
    s && s.strength === 'NONE' && s.reason !== 'SHORT_HISTORY' && ratio !== null && ratio >= STRONG_RATIO
      ? t('analysis.product.seasonality.NONE_VISIBLE', { ratio: formatNumber(ratio, { minimumFractionDigits: 2, maximumFractionDigits: 2 }) })
      : label0;
  const shown = s !== null && known.length > 0;
  return (
    <Block id='seasonality' title={t('analysis.product.seasonality.title')} description={t('analysis.product.seasonality.description')}>
      <p className='type-body-strong' data-testid='seasonality-label'>
        {label}
      </p>
      {shown ? (
        <>
          <IndexBars indices={s.indices} months={months} label={t('analysis.product.seasonality.indices')} />
          {ratio !== null ? (
            <Caption>
              {t('analysis.product.seasonality.formula', { max: two(max!), min: two(min!), ratio: two(ratio), threshold: formatNumber(STRONG_RATIO, { minimumFractionDigits: 1 }) })}
            </Caption>
          ) : null}
          {s.years.length > 0 ? (
            <div className='flex flex-col gap-1'>
              <Caption>{t('analysis.product.seasonality.years')}</Caption>
              <YearLines years={s.years} months={months} label={t('analysis.product.seasonality.years')} />
            </div>
          ) : null}
        </>
      ) : (
        <Caption>{t('analysis.product.seasonality.noneHint')}</Caption>
      )}
    </Block>
  );
}
