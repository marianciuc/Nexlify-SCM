import { useTranslation } from 'react-i18next';

import { useProductSales } from '@/api/analytics/forecast';
import { ErrorState } from '@/components/feedback/ErrorState';
import { LoadingState } from '@/components/feedback/LoadingState';
import { formatDate } from '@/lib/format';

import { analysisErrorCopy } from '../analysis-errors';
import { money, qty, signedPct } from '../analysis-format';
import { Undefined } from '../Undefined';

import { Block, Caption, Stat } from './Block';
import { Legend, WeeklyBars } from './charts';

/** "Sprzedaż": weekly sales by channel, velocities and trend with its formula. Every plan. */
export function SalesBlock({ productId, unit }: { productId: string; unit: string }) {
  const { t } = useTranslation();
  const query = useProductSales(productId, 52);
  const sales = query.data;
  const copy = query.isError ? analysisErrorCopy(t, query.error) : null;
  const hasSales = (sales?.weeks ?? []).some((w) => w.direct + w.market > 0);
  const per = (n: number | null) => t('analysis.product.sales.perWeek', { value: qty(n), unit });
  return (
    <Block id='sales' title={t('analysis.product.sales.title')} description={t('analysis.product.sales.description')}>
      {query.isLoading ? <LoadingState preset='chart' /> : null}
      {copy ? <ErrorState title={copy.title} description={copy.description} onRetry={() => void query.refetch()} /> : null}
      {sales ? (
        <>
          <div className='grid gap-2 sm:grid-cols-2 lg:grid-cols-4'>
            <Stat label={t('analysis.product.sales.v4')} value={per(sales.velocity4w)} note={t('analysis.product.sales.v4Formula')} testId='sales-v4' />
            <Stat label={t('analysis.product.sales.v13')} value={per(sales.velocity13w)} note={t('analysis.product.sales.v13Formula')} />
            <Stat label={t('analysis.product.sales.v52')} value={per(sales.velocity52w)} note={t('analysis.product.sales.v52Formula')} />
            <Stat
              label={t('analysis.product.sales.trend')}
              value={sales.trend === null ? <Undefined reason='NO_DEMAND' /> : signedPct(sales.trend)}
              note={sales.trend === null ? t('analysis.product.sales.trendNone') : t('analysis.product.sales.trendFormula', { v4: qty(sales.velocity4w), v13: qty(sales.velocity13w) })}
              testId='sales-trend'
            />
          </div>
          {hasSales ? (
            <>
              <WeeklyBars weeks={sales.weeks} label={t('analysis.product.sales.chart')} series={[{ key: 'direct', label: t('analysis.product.sales.direct') }, { key: 'market', label: t('analysis.product.sales.market') }]} />
              <Legend items={[{ label: t('analysis.product.sales.direct'), color: 1 }, { label: t('analysis.product.sales.market'), color: 2 }]} />
            </>
          ) : (
            <Caption>{t('analysis.product.sales.empty')}</Caption>
          )}
          <Caption>
            {t('analysis.product.sales.revenue', { value: money(sales.revenueNet) })} · {t('analysis.product.sales.lastSale', { date: sales.lastSaleAt ? formatDate(sales.lastSaleAt) : '—' })}
          </Caption>
        </>
      ) : null}
    </Block>
  );
}
