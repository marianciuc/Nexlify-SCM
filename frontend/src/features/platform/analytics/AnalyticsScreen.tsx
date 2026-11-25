import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import {
  ArrowUpRight,
  Calendar,
  Download,
  Leaf,
  PackageCheck,
  Route as RouteIcon,
  Truck,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  ANALYTICS_PERIODS,
  useCategorySharesQuery,
  useGmvOutcomeQuery,
  usePlatformKpisQuery,
  useSellerScoresQuery,
} from '@/api/platform/admin-ops-queries';
import type { PlatformKpis, SellerScoreRow } from '@/api/platform/admin-ops-types';
import { BarChartCard } from '@/components/charts/BarChartCard';
import { DonutChartCard } from '@/components/charts/DonutChartCard';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatDelta, formatMoney, formatMonth, formatMonthName, formatMonthShort, formatNumber, formatPercent } from '@/lib/format';
import { DashboardPage } from '@/patterns';


const column = createColumnHelper<SellerScoreRow>();

/** `−32 %` / `+5 pp` deltas: percent points use the `pp` unit (vault 85). */
const pp = (v: number) => `${formatNumber(v, { maximumFractionDigits: 1 }).replace(/^(?=\d)/, '+')} pp`;

function kpiCsvRows(t: ReturnType<typeof useTranslation>['t'], k: PlatformKpis): string[][] {
  return [
    [t('admin.platformAnalytics.kpi.savings'), k.buyerSavings ? formatMoney(k.buyerSavings) : ''],
    [t('admin.platformAnalytics.kpi.fill'), k.fillRate !== null ? formatPercent(k.fillRate, { maximumFractionDigits: 0 }) : ''],
    [t('admin.platformAnalytics.kpi.otif'), k.otif !== null ? formatPercent(k.otif) : ''],
    [t('admin.platformAnalytics.kpi.co2'), k.co2AvoidedTonnes !== null ? formatNumber(k.co2AvoidedTonnes) : ''],
  ];
}

/**
 * SCR-726 Analityka platformy (Figma 103:13642, S1 132:62822): KPI of real events only, GMV by delivery outcome,
 * category share, sellers by S_s. Period in the URL (`?period=YYYY-MM`), CSV export toast "Pobieranie…".
 */
export function AnalyticsScreen({ period, onPeriodChange }: { period: string; onPeriodChange: (period: string) => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const kpis = usePlatformKpisQuery(period);
  const gmv = useGmvOutcomeQuery();
  const shares = useCategorySharesQuery(period);
  const sellers = useSellerScoresQuery();
  const k = kpis.data;

  const kpiState = { loading: kpis.isLoading, error: kpis.isError, onRetry: () => void kpis.refetch() };
  const openProfile = React.useCallback(
    (row: SellerScoreRow) => void navigate({ to: '/admin/companies/$companyId', params: { companyId: row.companyId } }),
    [navigate]
  );

  const columns = React.useMemo<DataTableColumn<SellerScoreRow>[]>(
    () => [
      column.accessor('name', {
        header: t('admin.platformAnalytics.sellers.columns.seller'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title', label: t('admin.platformAnalytics.sellers.columns.seller') },
      }),
      column.accessor('score', {
        header: t('admin.platformAnalytics.sellers.columns.score'),
        cell: (info) => (
          <NumberCell>{info.getValue() === null ? t('admin.platformAnalytics.sellers.new') : formatNumber(info.getValue())}</NumberCell>
        ),
        enableSorting: false,
        meta: { type: 'number', width: '80px', mobile: 'trailing', label: t('admin.platformAnalytics.sellers.columns.score') },
      }),
      column.accessor('otif', {
        header: t('admin.platformAnalytics.sellers.columns.otif'),
        cell: (info) => <NumberCell>{info.getValue() === null ? EMPTY_VALUE : formatPercent(info.getValue(), { maximumFractionDigits: 0 })}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '90px', label: t('admin.platformAnalytics.sellers.columns.otif') },
      }),
      column.accessor('disputeRate', {
        header: t('admin.platformAnalytics.sellers.columns.disputes'),
        cell: (info) => <NumberCell>{info.getValue() === null ? EMPTY_VALUE : formatPercent(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '90px', label: t('admin.platformAnalytics.sellers.columns.disputes') },
      }),
      column.accessor('orders90d', {
        header: t('admin.platformAnalytics.sellers.columns.orders'),
        cell: (info) => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '160px', label: t('admin.platformAnalytics.sellers.columns.orders') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[{ label: t('admin.platformAnalytics.sellers.openProfile'), icon: ArrowUpRight, onSelect: () => openProfile(info.row.original) }]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openProfile, t]
  );

  const exportCsv = () => {
    toast.info(t('admin.platformAnalytics.downloading'), { duration: 3000 });
    const rows: string[][] = k ? kpiCsvRows(t, k) : [];
    (sellers.data ?? []).forEach((s) =>
      rows.push([`S_s · ${s.name}`, s.score === null ? t('admin.platformAnalytics.sellers.new') : String(s.score)])
    );
    downloadCsv(t('admin.platformAnalytics.csvFile', { period }), [t('admin.platformAnalytics.csv.metric'), t('admin.platformAnalytics.csv.value')], rows);
  };

  const gmvData = React.useMemo(
    () => (gmv.data ?? []).map((p) => ({ month: formatMonthShort(p.month), delivered: p.delivered, inTransit: p.inTransit, undelivered: p.undelivered })),
    [gmv.data]
  );
  const axisK = (v: number) => (v === 0 ? '0' : `${formatNumber(v / 1000)} k`);

  return (
    <DashboardPage
      header={{
        title: t('admin.platformAnalytics.title'),
        subtitle: t('admin.platformAnalytics.subtitle', { period: formatMonth(period) }),
        actions: (
          <>
            <FacetMenu
              icon={Calendar}
              label={t('admin.platformAnalytics.periodLabel')}
              renderTriggerLabel={(o) => o?.label}
              options={ANALYTICS_PERIODS.map((p) => ({ value: p, label: formatMonth(p, { capitalize: true }) }))}
              value={period}
              onValueChange={(p) => onPeriodChange(p || ANALYTICS_PERIODS[0])}
              align='end'
            />
            <Button variant='ghost' onClick={exportCsv} disabled={!k}>
              <Download aria-hidden />
              {t('admin.platformAnalytics.export')}
            </Button>
          </>
        ),
      }}
      above={
        k?.insufficientData ? (
          <Notice align='center' tone='warning' title={t('admin.platformAnalytics.insufficientData')} />
        ) : null
      }
      kpiLabel={t('admin.platformAnalytics.kpi.label')}
      kpis={
        <>
          <KpiCard
            {...kpiState}
            label={t('admin.platformAnalytics.kpi.savings')}
            icon={RouteIcon}
            value={k?.buyerSavings ? formatMoney(k.buyerSavings, { trimZeros: true }) : null}
            delta={k?.savingsVsSoloPct != null ? { value: formatDelta(k.savingsVsSoloPct, { maximumFractionDigits: 0 }), direction: 'up', positive: true } : undefined}
            comparison={t('admin.platformAnalytics.kpi.savingsComparison')}
          />
          <KpiCard
            {...kpiState}
            label={t('admin.platformAnalytics.kpi.fill')}
            icon={Truck}
            value={k?.fillRate != null ? formatPercent(k.fillRate, { maximumFractionDigits: 0 }) : null}
            delta={k?.fillDeltaPp != null ? { value: pp(k.fillDeltaPp), direction: k.fillDeltaPp >= 0 ? 'up' : 'down' } : undefined}
            comparison={t('admin.platformAnalytics.kpi.fillComparison')}
          />
          <KpiCard
            {...kpiState}
            label={t('admin.platformAnalytics.kpi.otif')}
            icon={PackageCheck}
            value={k?.otif != null ? formatPercent(k.otif) : null}
            delta={k?.otifDeltaPp != null ? { value: pp(k.otifDeltaPp), direction: k.otifDeltaPp >= 0 ? 'up' : 'down' } : undefined}
            comparison={k ? t('admin.platformAnalytics.kpi.otifComparison', { count: k.deliveries, formatted: formatNumber(k.deliveries) }) : null}
          />
          <KpiCard
            {...kpiState}
            label={t('admin.platformAnalytics.kpi.co2')}
            icon={Leaf}
            value={k?.co2AvoidedTonnes != null ? t('admin.platformAnalytics.kpi.co2Value', { value: formatNumber(k.co2AvoidedTonnes, { maximumFractionDigits: 1 }) }) : null}
            delta={k?.kmSaved != null ? { value: '', direction: 'up' } : undefined}
            comparison={k?.kmSaved != null ? t('admin.platformAnalytics.kpi.co2Comparison', { km: formatNumber(k.kmSaved) }) : null}
          />
        </>
      }
    >
      <div className='grid min-w-0 grid-cols-1 items-start gap-6 xl:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]'>
        <BarChartCard
          title={t('admin.platformAnalytics.gmv.title')}
          description={t('admin.platformAnalytics.gmv.description')}
          data={gmvData}
          categoryKey='month'
          stacked
          series={[
            { key: 'delivered', label: t('admin.platformAnalytics.gmv.delivered'), color: 1 },
            { key: 'inTransit', label: t('admin.platformAnalytics.gmv.inTransit'), color: 2 },
            { key: 'undelivered', label: t('admin.platformAnalytics.gmv.undelivered'), color: 3 },
          ]}
          axisFormatter={axisK}
          valueFormatter={(v) => formatMoney(v, { trimZeros: true })}
          loading={gmv.isLoading}
          error={gmv.isError}
          onRetry={() => void gmv.refetch()}
          empty={gmv.isSuccess && gmvData.length === 0}
          height={180}
        />
        <DonutChartCard
          title={t('admin.platformAnalytics.shares.title')}
          description={t('admin.platformAnalytics.shares.description', { month: formatMonthName(period) })}
          slices={(shares.data?.slices ?? []).map((s) => ({ key: s.key, label: s.label, value: s.share }))}
          centerValue={shares.data ? formatNumber(shares.data.items) : null}
          centerLabel={t('admin.platformAnalytics.shares.center')}
          valueFormatter={(v) => formatPercent(v, { maximumFractionDigits: 0 })}
          loading={shares.isLoading}
          error={shares.isError}
          onRetry={() => void shares.refetch()}
          empty={shares.isSuccess && shares.data.slices.length === 0}
        />
      </div>
      <Section title={t('admin.platformAnalytics.sellers.title')}>
        <DataTable
          label={t('admin.platformAnalytics.sellers.tableLabel')}
          columns={columns}
          data={sellers.data ?? []}
          getRowId={(row) => row.companyId}
          loading={sellers.isLoading}
          error={sellers.isError ? { title: t('admin.platformAnalytics.loadError'), onRetry: () => void sellers.refetch() } : null}
          empty={<EmptyState size='inline' title={t('admin.platformAnalytics.sellers.empty')} />}
        />
      </Section>
    </DashboardPage>
  );
}
