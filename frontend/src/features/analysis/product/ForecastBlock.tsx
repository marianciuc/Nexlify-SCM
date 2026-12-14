import { useTranslation } from 'react-i18next';

import type { CandidateView, ReplenishmentDetail } from '@/api/analytics/forecast-types';
import { Notice } from '@/components/feedback/Notice';
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { formatNumber } from '@/lib/format';

import { pct, qty } from '../analysis-format';
import { Undefined } from '../Undefined';

import { Block, Caption } from './Block';
import { ForecastChart, Legend } from './charts';
import { methodLabel } from './reorder-explanation';

/** `0.0123` → "1 %"; bias is a signed fraction: positive = the forecast is too high. */
const biasText = (t: (k: string, o?: Record<string, unknown>) => string, bias: number | null): string | null => {
  if (bias === null) return null;
  const rounded = Math.round(Math.abs(bias) * 100);
  if (rounded === 0) return t('analysis.product.forecast.biasNone');
  return t(bias > 0 ? 'analysis.product.forecast.biasHigh' : 'analysis.product.forecast.biasLow', { pct: formatNumber(rounded) });
};

function CandidatesTable({ candidates, chosen }: { candidates: CandidateView[]; chosen: string | null }) {
  const { t } = useTranslation();
  const n = (v: number | null, d = 2) => (v === null ? null : formatNumber(v, { minimumFractionDigits: d, maximumFractionDigits: d }));
  return (
    <div className='overflow-x-auto'>
      <Table data-testid='candidates'>
        <TableHeader>
          <TableRow>
            <TableHead>{t('analysis.product.forecast.candidates.method')}</TableHead>
            <TableHead className='text-right'>α</TableHead>
            <TableHead className='text-right'>WAPE</TableHead>
            <TableHead className='text-right'>{t('analysis.product.forecast.candidates.bias')}</TableHead>
            <TableHead className='text-right'>MASE</TableHead>
            <TableHead className='text-right'>σ<sub>e</sub></TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {candidates.map((c) => (
            <TableRow key={c.method} data-chosen={c.method === chosen}>
              <TableCell>
                {t(`analysis.replenishment.method.${c.method}`)}
                {c.method === chosen ? <span className='type-caption ml-2 text-primary'>{t('analysis.product.forecast.candidates.chosen')}</span> : null}
              </TableCell>
              <TableCell className='text-right tabular-nums'>{c.alpha === null ? '—' : formatNumber(c.alpha, { maximumFractionDigits: 2 })}</TableCell>
              <TableCell className='text-right tabular-nums'>{c.wape === null ? <Undefined reason={c.reason} /> : pct(c.wape)}</TableCell>
              <TableCell className='text-right tabular-nums'>{c.bias === null ? <Undefined reason={c.reason} /> : (n(c.bias * 100, 1) ?? '—') + ' %'}</TableCell>
              <TableCell className='text-right tabular-nums'>{c.mase === null ? <Undefined reason={c.maseReason ?? c.reason} /> : n(c.mase)}</TableCell>
              <TableCell className='text-right tabular-nums'>{c.sigmaE === null ? <Undefined reason={c.reason} /> : n(c.sigmaE, 1)}</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

/** "Prognoza" (Pro): history, backtest window and 12-week forecast with the 80 % band; method, error and baseline. */
export function ForecastBlock({ detail }: { detail: ReplenishmentDetail }) {
  const { t } = useTranslation();
  const { item } = detail;
  const chosen = detail.candidates.find((c) => c.method === item.method) ?? null;
  const hasForecast = item.method !== null && detail.forecast.length > 0;
  const withError = detail.candidates.filter((c) => c.wape !== null).length;

  if (!hasForecast) {
    return (
      <Block id='forecast' title={t('analysis.product.forecast.title')}>
        <Notice tone='info' title={t('analysis.product.forecast.none.title')} description={t(`analysis.reasons.${item.wapeReason ?? (item.status === 'EXCLUDED' ? 'EXCLUDED' : 'NO_HISTORY')}`, { defaultValue: t('analysis.reasons.generic') })} />
      </Block>
    );
  }

  // the numbers behind the error, only when they reproduce the figure the run stored (the points are rounded)
  const sumA = detail.backtest.reduce((s, p) => s + p.actual, 0);
  const sumAbs = detail.backtest.reduce((s, p) => s + Math.abs(p.actual - p.forecast), 0);
  const reproduces = item.wape !== null && sumA > 0 && Math.abs(sumAbs / sumA - item.wape) < 0.005;
  const gap = item.wape !== null && detail.baselineWape !== null ? Math.round((detail.baselineWape - item.wape) * 100) : null;
  const bias = biasText(t, chosen?.bias ?? null);

  return (
    <Block id='forecast' title={t('analysis.product.forecast.title')} description={t('analysis.product.forecast.description', { weeks: detail.forecast.length })}>
      <p className='type-body' data-testid='forecast-method'>
        {t('analysis.product.forecast.method', { method: methodLabel(t, item.method!, chosen?.alpha) })}
      </p>
      <div className='flex flex-col gap-0.5' data-testid='forecast-error'>
        {item.wape === null ? (
          <p className='type-body-strong'>
            {t('analysis.product.forecast.errorLabel')} <Undefined reason={item.wapeReason ?? 'TOO_FEW_WEEKS'} />
          </p>
        ) : (
          <p className='type-body-strong'>{t('analysis.product.forecast.error', { wape: pct(item.wape), quality: item.wapeQuality ? t(`analysis.replenishment.quality.${item.wapeQuality}`) : '—' })}</p>
        )}
        {gap !== null ? (
          <p className='type-body' data-testid='forecast-baseline'>
            {gap > 0
              ? t('analysis.product.forecast.betterThanBaseline', { pp: gap, baseline: pct(detail.baselineWape) })
              : gap < 0
                ? t('analysis.product.forecast.worseThanBaseline', { pp: -gap, baseline: pct(detail.baselineWape) })
                : t('analysis.product.forecast.sameAsBaseline', { baseline: pct(detail.baselineWape) })}
          </p>
        ) : null}
        {bias ? <p className='type-body'>{bias}</p> : null}
        <Caption>
          {reproduces
            ? t('analysis.product.forecast.wapeFormulaValues', { abs: qty(Math.round(sumAbs * 100) / 100), sum: qty(Math.round(sumA * 100) / 100), weeks: detail.backtest.length })
            : t('analysis.product.forecast.wapeFormula', { weeks: detail.backtest.length })}
        </Caption>
      </div>
      <ForecastChart
        history={detail.history}
        backtest={detail.backtest}
        forecast={detail.forecast}
        labels={{
          actual: t('analysis.product.forecast.legend.actual'),
          backtest: t('analysis.product.forecast.legend.backtest'),
          forecast: t('analysis.product.forecast.legend.forecast'),
          band: t('analysis.product.forecast.legend.band'),
          window: t('analysis.product.forecast.legend.window', { weeks: detail.backtest.length }),
          aria: t('analysis.product.forecast.chart'),
        }}
      />
      <Legend
        items={[
          { label: t('analysis.product.forecast.legend.actual'), color: 1 },
          { label: t('analysis.product.forecast.legend.backtest'), color: 4, dashed: true },
          { label: t('analysis.product.forecast.legend.forecast'), color: 2 },
          { label: t('analysis.product.forecast.legend.band'), color: 2, band: true },
        ]}
      />
      {withError > 1 ? <Caption data-testid='forecast-optimism'>{t('analysis.product.forecast.optimism', { count: withError })}</Caption> : null}
      <Collapsible>
        <CollapsibleTrigger className='type-body-strong text-primary underline-offset-2 hover:underline'>{t('analysis.product.forecast.details')}</CollapsibleTrigger>
        <CollapsibleContent className='pt-2'>
          <CandidatesTable candidates={detail.candidates} chosen={item.method} />
          <Caption className='pt-2'>{t('analysis.product.forecast.candidates.hint')}</Caption>
        </CollapsibleContent>
      </Collapsible>
    </Block>
  );
}
