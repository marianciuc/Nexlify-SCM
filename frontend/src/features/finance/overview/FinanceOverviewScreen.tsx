import { Banknote, Calendar, Download, FileText, Percent, Receipt, TrendingUp, TriangleAlert, Undo2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePlatformFinanceQuery, type PlatformFinanceSummary } from '@/api/finance';
import { BarChartCard } from '@/components/charts/BarChartCard';
import { FacetMenu } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { ErrorState } from '@/components/feedback/ErrorState';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { formatDate, formatDelta, formatMoney, formatNumber, intlLocale } from '@/lib/format';
import { DashboardPage } from '@/patterns';

import { IconList, IconListItem } from '../common';

/** Periods of the "Okres" switch (84 SCR-601.04), newest first. */
export const FINANCE_PERIODS = ['2026-11', '2026-10', '2026-09'] as const;

const monthName = (period: string, style: 'long' | 'short' = 'long') => {
  const [y, m] = period.split('-').map(Number);
  return new Intl.DateTimeFormat(intlLocale(), { month: style, timeZone: 'UTC' })
    .format(new Date(Date.UTC(y!, m! - 1, 15)))
    .replace('.', '');
};
const periodLabel = (period: string) => `${monthName(period)} ${period.slice(0, 4)}`;
const previousPeriod = (period: string) => {
  const [y, m] = period.split('-').map(Number);
  const d = new Date(Date.UTC(y!, m! - 2, 15));
  return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, '0')}`;
};
const thousands = (v: number) => (v === 0 ? '0' : `${formatNumber(v / 1000)} k`);
const wholeMoney = (v: string | number) => formatMoney(v, { trimZeros: true });

/** SCR-601 Finanse platformy (Figma 109:1107): KPIs, revenue chart, shortcuts; E "Brak transakcji w okresie". */
export function FinanceOverviewScreen({ period, onPeriodChange }: { period: string; onPeriodChange: (period: string) => void }) {
  const { t } = useTranslation();
  const query = usePlatformFinanceQuery(period);
  const data = query.data;
  const empty = query.isSuccess && !data;

  const exportCsv = () => {
    if (!data) return;
    downloadCsv(
      `${t('finance.overview.csvFile')}-${period}`,
      [t('finance.common.period'), t('finance.overview.chart.commission'), t('finance.overview.chart.logistics'), t('finance.overview.chart.other')],
      data.months.map((m) => [m.month, m.commission, m.logisticsMargin, m.other])
    );
  };

  return (
    <DashboardPage
      header={{
        title: t('finance.overview.title'),
        subtitle: data
          ? t('finance.overview.subtitle', { period: periodLabel(period), date: formatDate(data.asOf).slice(0, 5) })
          : t('finance.overview.subtitleEmpty', { period: periodLabel(period) }),
        actions: (
          <>
            <FacetMenu
              label={t('finance.common.period')}
              icon={Calendar}
              align='end'
              renderTriggerLabel={(o) => t('finance.common.periodValue', { period: o?.label ?? periodLabel(period) })}
              options={FINANCE_PERIODS.map((p) => ({ value: p, label: periodLabel(p) }))}
              value={period}
              onValueChange={(p) => onPeriodChange(p || FINANCE_PERIODS[0])}
            />
            <Button variant='outline' disabled={!data} onClick={exportCsv}>
              <Download aria-hidden />
              {t('finance.common.exportCsv')}
            </Button>
          </>
        ),
      }}
      kpiLabel={t('finance.overview.kpi.label')}
      kpis={empty || query.isError ? undefined : <OverviewKpis data={data} loading={query.isLoading} period={period} />}
    >
      {query.isError ? (
        <ErrorState title={t('finance.common.loadError')} onRetry={() => void query.refetch()} />
      ) : empty ? (
        <EmptyState size='page' title={t('finance.overview.empty.title')} />
      ) : (
        <div className='grid min-w-0 gap-6 lg:grid-cols-[minmax(0,1fr)_400px]'>
          <RevenueChart data={data} loading={query.isLoading} />
          <Shortcuts data={data} />
        </div>
      )}
    </DashboardPage>
  );
}

function OverviewKpis({ data, loading, period }: { data: PlatformFinanceSummary | null | undefined; loading: boolean; period: string }) {
  const { t } = useTranslation();
  const vsPrevious = t('finance.overview.kpi.vsPrevious', { month: monthName(previousPeriod(period)) });
  const pp = (v: number) => `${formatNumber(v, { minimumFractionDigits: 2, maximumFractionDigits: 2 }).replace('-', '−')}\u00a0pp`;
  return (
    <>
      <KpiCard
        label={t('finance.overview.kpi.gmv')}
        icon={Banknote}
        loading={loading}
        value={data ? wholeMoney(data.gmv) : null}
        delta={data ? { value: formatDelta(data.gmvDeltaPct), direction: data.gmvDeltaPct >= 0 ? 'up' : 'down' } : undefined}
        comparison={vsPrevious}
      />
      <KpiCard
        label={t('finance.overview.kpi.revenue')}
        icon={TrendingUp}
        loading={loading}
        value={data ? wholeMoney(data.revenue) : null}
        delta={data ? { value: formatDelta(data.revenueDeltaPct), direction: data.revenueDeltaPct >= 0 ? 'up' : 'down' } : undefined}
        comparison={t('finance.overview.kpi.revenueNote')}
      />
      <KpiCard
        label={t('finance.overview.kpi.takeRate')}
        icon={Percent}
        loading={loading}
        value={data ? `${formatNumber(data.takeRate)}\u00a0%` : null}
        delta={
          data
            ? { value: data.takeRateDeltaPp > 0 ? `+${pp(data.takeRateDeltaPp)}` : pp(data.takeRateDeltaPp), direction: data.takeRateDeltaPp >= 0 ? 'up' : 'down' }
            : undefined
        }
        comparison={
          data
            ? t('finance.overview.kpi.takeRateTarget', {
                from: formatNumber(data.takeRateTarget[0], { minimumFractionDigits: 1 }),
                to: formatNumber(data.takeRateTarget[1], { minimumFractionDigits: 1 }),
              })
            : null
        }
      />
      <KpiCard
        label={t('finance.overview.kpi.invoices')}
        icon={FileText}
        loading={loading}
        value={data ? formatNumber(data.commissionInvoices) : null}
        comparison={data ? t('finance.overview.kpi.invoicesToIssue', { count: data.commissionInvoicesToIssue }) : null}
      />
    </>
  );
}

function RevenueChart({ data, loading }: { data: PlatformFinanceSummary | null | undefined; loading: boolean }) {
  const { t } = useTranslation();
  const rows = React.useMemo(
    () => (data?.months ?? []).map((m) => ({ month: monthName(m.month, 'short'), commission: m.commission, logistics: m.logisticsMargin, other: m.other })),
    [data]
  );
  return (
    <BarChartCard
      title={t('finance.overview.chart.title')}
      description={t('finance.overview.chart.description')}
      loading={loading}
      data={rows}
      categoryKey='month'
      stacked
      series={[
        { key: 'commission', label: t('finance.overview.chart.commission'), color: 1 },
        { key: 'logistics', label: t('finance.overview.chart.logistics'), color: 2 },
        { key: 'other', label: t('finance.overview.chart.other'), color: 3 },
      ]}
      axisFormatter={thousands}
      valueFormatter={(v) => wholeMoney(v)}
    />
  );
}

function Shortcuts({ data }: { data: PlatformFinanceSummary | null | undefined }) {
  const { t } = useTranslation();
  const s = data?.shortcuts;
  return (
    <Section title={t('finance.overview.shortcuts.title')} contentClassName='pt-1'>
      <IconList label={t('finance.overview.shortcuts.title')}>
        <IconListItem
          icon={Receipt}
          title={t('finance.overview.shortcuts.accruals')}
          description={s ? t('finance.overview.shortcuts.accrualsDescription', { count: s.accruals, pending: s.accrualsPending }) : null}
          link={{ to: '/admin/finance/commissions' }}
        />
        <IconListItem
          icon={Percent}
          title={t('finance.overview.shortcuts.rates')}
          description={s ? t('finance.overview.shortcuts.ratesDescription', { count: s.rateCategories, date: formatDate(s.lastRateChange).slice(0, 5) }) : null}
          link={{ to: '/admin/finance/rates' }}
        />
        <IconListItem
          icon={Banknote}
          title={t('finance.overview.shortcuts.transfers')}
          description={
            s
              ? s.unassignedTransfers
                ? t('finance.overview.shortcuts.transfersDescription', { count: s.unassignedTransfers })
                : t('finance.overview.shortcuts.transfersNone')
              : null
          }
          trailing={s?.unassignedTransfers ? <StatusChip tone='warning' icon={TriangleAlert} label={formatNumber(s.unassignedTransfers)} /> : null}
          link={{ to: '/admin/finance/transfers' }}
        />
        <IconListItem
          icon={Undo2}
          title={t('finance.overview.shortcuts.refunds')}
          description={
            s
              ? s.refundsToDo
                ? t('finance.overview.shortcuts.refundsDescription', { count: s.refundsToDo })
                : t('finance.overview.shortcuts.refundsNone')
              : null
          }
          trailing={s?.refundsToDo ? <StatusChip tone='info' icon={Undo2} label={formatNumber(s.refundsToDo)} /> : null}
          link={{ to: '/admin/finance/refunds' }}
        />
      </IconList>
    </Section>
  );
}
