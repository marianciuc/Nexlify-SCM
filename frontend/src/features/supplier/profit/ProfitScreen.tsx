import { useNavigate } from '@tanstack/react-router';
import { Banknote, Calendar, Download, Eye, Layers, Percent, ShieldOff, TrendingUp } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useProfitReportQuery } from '@/api/analytics/seller-queries';
import type { ProfitOrderRow, ProfitPeriod } from '@/api/analytics/seller-types';
import { LineChartCard } from '@/components/charts/LineChartCard';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell } from '@/components/data/DataTableCells';
import { ChoiceMenu } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { formatCompactAxis, formatDate, formatDayMonth, formatMoney } from '@/lib/format';
import { DashboardPage } from '@/patterns/DashboardPage';
import { StateFrame } from '@/patterns/StateFrame';

import { pct, ReportsNav, useCanSeeMoney } from '../common/sales';

const PERIODS: ProfitPeriod[] = ['30d', '90d', 'month'];
/** KPI amounts are rounded to złoty (Figma "115 420 zł"). */
const kpiMoney = (value: string) => formatMoney(Math.round(Number(value)), { trimZeros: true });

/** SCR-222 Rentowność. 84: .01 Okres, .02 row → SCR-223, .03 Eksport CSV. */
export function ProfitScreen({ period, onPeriodChange }: { period: ProfitPeriod; onPeriodChange: (period: ProfitPeriod) => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const money = useCanSeeMoney();
  const query = useProfitReportQuery(period);
  const report = query.data;

  const open = React.useCallback((row: ProfitOrderRow) => void navigate({ to: '/supplier/profit/$orderId', params: { orderId: row.orderId } }), [navigate]);

  const columns = React.useMemo<DataTableColumn<ProfitOrderRow>[]>(
    () => [
      { id: 'number', header: t('supplier.sales.profit.table.order'), meta: { label: t('supplier.sales.profit.table.order'), type: 'mono', mobile: 'title', width: '170px' }, cell: ({ row }) => row.original.number },
      { id: 'buyer', header: t('supplier.sales.profit.table.buyer'), meta: { label: t('supplier.sales.profit.table.buyer'), mobile: 'subtitle' }, cell: ({ row }) => row.original.buyer },
      { id: 'revenue', header: t('supplier.sales.profit.table.revenue'), meta: { label: t('supplier.sales.profit.table.revenue'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.profit.revenue) },
      { id: 'cogs', header: t('supplier.sales.profit.table.cogs'), meta: { label: t('supplier.sales.profit.table.cogs'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.profit.cogs) },
      { id: 'commission', header: t('supplier.sales.profit.table.commission'), meta: { label: t('supplier.sales.profit.table.commission'), type: 'number', width: '110px' }, cell: ({ row }) => formatMoney(row.original.profit.commission) },
      { id: 'profit', header: t('supplier.sales.profit.table.profit'), meta: { label: t('supplier.sales.profit.table.profit'), type: 'number', width: '120px', mobile: 'trailing' }, cell: ({ row }) => <span className='type-body-strong'>{formatMoney(row.original.profit.profit)}</span> },
      { id: 'margin', header: t('supplier.sales.profit.table.margin'), meta: { label: t('supplier.sales.profit.table.margin'), type: 'number', width: '90px' }, cell: ({ row }) => pct(row.original.profit.marginPct) },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => <ActionsCell label={t('supplier.sales.common.more')} actions={[{ label: t('supplier.sales.profit.openOrder'), icon: Eye, onSelect: () => open(row.original) }]} />,
      },
    ],
    [t, open],
  );

  const exportCsv = () => {
    if (!report) return;
    toast.info(t('supplier.sales.orders.downloading'));
    downloadCsv(
      `rentownosc-${period}.csv`,
      ['Zamówienie', 'Kupujący', 'Data', 'Przychód', 'COGS', 'Prowizja', 'Zysk', 'Marża %'],
      report.orders.map((o) => [o.number, o.buyer, formatDate(o.placedAt), o.profit.revenue, o.profit.cogs, o.profit.commission, o.profit.profit, o.profit.marginPct].map((v) => String(v).replace('.', ','))),
    );
  };

  const header = {
    title: t('supplier.sales.profit.title'),
    subtitle: t('supplier.sales.profit.subtitle'),
    actions: (
      <>
        <ChoiceMenu
          trigger={
            <Button variant='outline'>
              <Calendar aria-hidden />
              {t(`supplier.sales.profit.periods.${period}`)}
            </Button>
          }
          options={PERIODS.map((p) => ({ value: p, label: t(`supplier.sales.profit.periods.${p}`) }))}
          value={period}
          onChange={(v) => onPeriodChange(v as ProfitPeriod)}
        />
        <Button variant='ghost' onClick={exportCsv} disabled={!money || !report?.orders.length}>
          <Download aria-hidden />
          {t('supplier.sales.orders.export')}
        </Button>
      </>
    ),
  };

  if (!money) {
    return (
      <DashboardPage header={header} above={<ReportsNav />}>
        <Notice tone='info' layout='banner' title={t('supplier.sales.profit.noFinance.title')}>
          {t('supplier.sales.profit.noFinance.text')}
        </Notice>
        <StateFrame type='noPermission' requiredRole={t('supplier.sales.profit.noFinance.role')} icon={ShieldOff} />
      </DashboardPage>
    );
  }

  const empty = report && report.orders.length === 0;
  const loading = query.isLoading;
  return (
    <DashboardPage
      header={header}
      above={<ReportsNav />}
      kpiLabel={t('supplier.sales.profit.kpi.label')}
      kpis={
        empty ? undefined : (
          <>
            <KpiCard
              label={t('supplier.sales.profit.kpi.revenue')}
              icon={Banknote}
              loading={loading}
              error={query.isError}
              onRetry={() => void query.refetch()}
              value={report ? kpiMoney(report.revenue) : undefined}
              delta={report ? { value: `+${report.revenueDeltaPct}\u00a0%`, direction: 'up' } : undefined}
              comparison={t(`supplier.sales.profit.periodsShort.${period}`)}
            />
            <KpiCard
              label={t('supplier.sales.profit.kpi.cogs')}
              icon={Layers}
              loading={loading}
              error={query.isError}
              value={report ? kpiMoney(report.cogs) : undefined}
              delta={{ value: '', direction: 'up', positive: true }}
              comparison={t('supplier.sales.profit.kpi.cogsHint')}
            />
            <KpiCard
              label={t('supplier.sales.profit.kpi.commission')}
              icon={Percent}
              loading={loading}
              error={query.isError}
              value={report ? kpiMoney(report.commission) : undefined}
              delta={{ value: '', direction: 'up', positive: true }}
              comparison={report ? pct(report.commissionPct) : undefined}
            />
            <KpiCard
              label={t('supplier.sales.profit.kpi.profit')}
              icon={TrendingUp}
              loading={loading}
              error={query.isError}
              value={report ? kpiMoney(report.profit) : undefined}
              delta={report ? { value: `+${report.profitDeltaPct}\u00a0%`, direction: 'up' } : undefined}
              comparison={report ? t('supplier.sales.profit.kpi.margin', { margin: pct(report.marginPct) }) : undefined}
            />
          </>
        )
      }
    >
      {empty ? (
        <EmptyState size='page' title={t('supplier.sales.profit.empty')} description={t('supplier.sales.profit.emptyText')} />
      ) : (
        <>
          <LineChartCard
            title={t('supplier.sales.profit.chart.title')}
            description={t('supplier.sales.profit.chart.description', { period: t(`supplier.sales.profit.periods.${period}`).toLowerCase() })}
            loading={loading}
            error={query.isError}
            onRetry={() => void query.refetch()}
            data={(report?.trend ?? []).map((p) => ({ day: formatDayMonth(p.label), current: p.current, previous: p.previous }))}
            categoryKey='day'
            series={[
              { key: 'current', label: t('supplier.sales.profit.chart.current'), color: 1 },
              { key: 'previous', label: t('supplier.sales.profit.chart.previous'), color: 2 },
            ]}
            valueFormatter={(v) => formatMoney(v)}
            axisFormatter={formatCompactAxis}
          />
          <Section title={t('supplier.sales.profit.table.title')} contentClassName='pt-3'>
            <DataTable
              label={t('supplier.sales.profit.table.title')}
              columns={columns}
              data={report?.orders ?? []}
              getRowId={(r) => r.orderId}
              loading={loading}
              error={query.isError ? { onRetry: () => void query.refetch() } : null}
              onRowClick={open}
            />
          </Section>
        </>
      )}
    </DashboardPage>
  );
}
