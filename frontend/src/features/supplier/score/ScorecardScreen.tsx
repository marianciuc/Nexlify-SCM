import { CircleHelp, Info, Lightbulb } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSellerScorecardQuery } from '@/api/analytics/seller-queries';
import type { ScoreComponent } from '@/api/analytics/seller-types';
import { LineChartCard } from '@/components/charts/LineChartCard';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { sellerLevel } from '@/components/status/tier-levels';
import { TierBadge } from '@/components/status/TierBadge';
import { Button } from '@/components/ui/button';
import { Progress } from '@/components/ui/progress';
import { formatMonthShort, formatNumber } from '@/lib/format';
import { DashboardPage } from '@/patterns/DashboardPage';
import { StateFrame } from '@/patterns/StateFrame';

import { pct, ReportsNav } from '../common/sales';

const scoreBand = (score: number) => (score >= 80 ? 'veryGood' : score >= 60 ? 'good' : score >= 40 ? 'warning' : 'excluded');

function ComponentCard({ component }: { component: ScoreComponent }) {
  const { t } = useTranslation();
  const digits = component.id === 'otif' ? 0 : 1;
  return (
    <section aria-labelledby={`score-${component.id}`} className='flex min-w-0 flex-col gap-3 rounded-xl border border-border bg-card p-5 shadow-xs'>
      <h2 id={`score-${component.id}`} className='type-heading-3 text-card-foreground'>
        {t(`supplier.sales.score.components.${component.id}.title`)}
      </h2>
      <p className='type-kpi tabular-nums text-card-foreground'>{pct(component.valuePct, digits)}</p>
      <div className='flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1'>
        <span className='type-caption text-muted-foreground'>{t('supplier.sales.score.weight', { weight: component.weightPct })}</span>
        <span className='type-caption-strong text-foreground'>
          {t(`supplier.sales.score.components.${component.id}.detail`, { count: component.count, total: component.total, accepted: component.accepted ?? 0 })}
        </span>
      </div>
      <Progress value={component.score} aria-label={t('supplier.sales.score.componentScore', { name: t(`supplier.sales.score.components.${component.id}.title`), score: component.score })} />
    </section>
  );
}

/** SCR-227 Ocena sprzedawcy (S_s, 90 days). S1 NEW · S2 < 60 · S3 < 40 (`?scenario=new|low|excluded`). 84: .01 Jak poprawić ocenę? */
export function ScorecardScreen() {
  const { t } = useTranslation();
  const query = useSellerScorecardQuery();
  const [tips, setTips] = React.useState(false);
  const card = query.data;
  const score = card?.score ?? null;
  const band = score !== null ? scoreBand(score) : null;
  const year = new Date().getFullYear();

  return (
    <DashboardPage
      header={{
        title: (
          <span className='flex flex-wrap items-center gap-3'>
            {t('supplier.sales.score.title')}
            {score !== null ? (
              <TierBadge scale='seller' level={sellerLevel(score)} label={t('supplier.sales.score.badge', { score, band: t(`supplier.sales.score.bands.${band}`) })} />
            ) : card ? (
              <TierBadge scale='seller' level='Mid' label={t('supplier.sales.score.new')} />
            ) : null}
          </span>
        ),
        subtitle: card ? t('supplier.sales.score.subtitle', { days: card.windowDays, count: card.ordersInWindow }) : undefined,
        actions: (
          <Button variant='outline' aria-expanded={tips} aria-controls='score-tips' onClick={() => setTips((v) => !v)}>
            <CircleHelp aria-hidden />
            {t('supplier.sales.score.howTo')}
          </Button>
        ),
      }}
      above={
        <>
          <ReportsNav />
          {card && score === null ? (
            <Notice tone='info' layout='banner' title={t('supplier.sales.score.state.new.title')}>
              {t('supplier.sales.score.state.new.text')}
            </Notice>
          ) : score !== null && score < 40 ? (
            <Notice tone='warning' layout='banner' title={t('supplier.sales.score.state.excluded.title')}>
              {t('supplier.sales.score.state.excluded.text', { score })}
            </Notice>
          ) : score !== null && score < 60 ? (
            <Notice tone='warning' layout='banner' title={t('supplier.sales.score.state.low.title')}>
              {t('supplier.sales.score.state.low.text')}
            </Notice>
          ) : null}
        </>
      }
    >
      {query.isError ? (
        <StateFrame type='error' onRetry={() => void query.refetch()} />
      ) : (
        <>
          {tips ? (
            <Section id='score-tips' title={t('supplier.sales.score.tips.title')}>
              <ul className='flex flex-col gap-2'>
                {(['otif', 'disputes', 'cancellations', 'stock'] as const).map((key) => (
                  <li key={key} className='flex items-start gap-2 type-body text-foreground'>
                    <Lightbulb aria-hidden className='mt-0.5 size-4 shrink-0 text-status-warning-fg' />
                    {t(`supplier.sales.score.tips.${key}`)}
                  </li>
                ))}
              </ul>
            </Section>
          ) : null}
          <div role='group' aria-label={t('supplier.sales.score.componentsLabel')} className='grid grid-cols-1 gap-4 md:grid-cols-3 lg:gap-6'>
            {(card?.components ?? []).map((c) => (
              <ComponentCard key={c.id} component={c} />
            ))}
          </div>
          <Notice tone='info' title={t('supplier.sales.score.thresholds.title')} icon={Info}>
            {t('supplier.sales.score.thresholds.text')}
          </Notice>
          <LineChartCard
            title={t('supplier.sales.score.chart.title')}
            description={t('supplier.sales.score.chart.description')}
            loading={query.isLoading}
            data={(card?.history ?? []).map((h) => ({ month: formatMonthShort(h.label), current: h.current, previous: h.previous }))}
            categoryKey='month'
            series={[
              { key: 'current', label: String(year), color: 1 },
              { key: 'previous', label: String(year - 1), color: 2 },
            ]}
            valueFormatter={(v) => formatNumber(v)}
          />
        </>
      )}
    </DashboardPage>
  );
}
