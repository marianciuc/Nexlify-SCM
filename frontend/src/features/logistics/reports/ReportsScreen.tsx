import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Banknote, Boxes, CalendarDays, CircleCheck, Download, Inbox, Route as RouteIcon, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { reportMonths, useLogisticsReportQuery, type ReportRun } from '@/api/logistics';
import { BarChartCard } from '@/components/charts/BarChartCard';
import { LineChartCard } from '@/components/charts/LineChartCard';
import { DataTable } from '@/components/data/DataTable';
import { MonoCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { formatDate, formatDayMonth, formatMoney, formatNumber, intlLocale } from '@/lib/format';
import { DashboardPage, StateFrame } from '@/patterns';

import { useLogisticsPath } from '../shared/base';

/** `76 %`, `96,4 %`, `−32 %` (spaced percent as in Figma and the planner). */
const pct = (fraction: number, digits = 0) => `${formatNumber(fraction * 100, { maximumFractionDigits: digits })} %`;

const monthDate = (month: string) => new Date(`${month}-15T12:00:00`);

function useMonthFormat() {
  const { i18n } = useTranslation();
  return React.useMemo(() => {
    const locale = intlLocale(i18n.language as 'pl');
    const long = new Intl.DateTimeFormat(locale, { month: 'long', year: 'numeric' });
    const short = new Intl.DateTimeFormat(locale, { month: 'short' });
    return {
      long: (month: string) => long.format(monthDate(month)),
      /** Capitalised for the period button. */
      title: (month: string) => {
        const s = long.format(monthDate(month));
        return s.charAt(0).toUpperCase() + s.slice(1);
      },
      short: (month: string) => short.format(monthDate(month)).replace('.', ''),
    };
  }, [i18n.language]);
}

const col = createColumnHelper<ReportRun>();

/** SCR-401 Raporty logistyki (/logistics/reports): KPIs from completed trips only (82; flow 45 §economy). */
export function ReportsScreen() {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const navigate = useNavigate();
  const months = useMonthFormat();
  const monthOptions = React.useMemo(() => reportMonths(), []);
  const [month, setMonth] = React.useState(monthOptions[0]!);
  const query = useLogisticsReportQuery(month);
  const report = query.data;

  const openRun = React.useCallback(
    (run: ReportRun) => void navigate({ to: lp('/planner/runs/$runId'), params: { runId: run.id } }),
    [navigate, lp]
  );

  const columns = React.useMemo(
    () => [
      col.accessor('number', {
        header: t('logistics.reports.runs.col.run'),
        meta: { type: 'mono', width: '140px', mobile: 'title' },
        cell: c => <MonoCell>#{c.getValue()}</MonoCell>,
      }),
      col.accessor('date', {
        header: t('logistics.reports.runs.col.date'),
        meta: { width: '150px', mobile: 'subtitle' },
        cell: c => <TextCell>{formatDate(`${c.getValue()}T12:00:00`)}</TextCell>,
      }),
      col.accessor('trips', {
        header: t('logistics.reports.runs.col.trips'),
        meta: { type: 'number', width: '80px' },
        cell: c => <NumberCell>{formatNumber(c.getValue())}</NumberCell>,
      }),
      col.accessor('shipments', {
        header: t('logistics.reports.runs.col.shipments'),
        meta: { type: 'number', width: '100px' },
        cell: c => <NumberCell>{formatNumber(c.getValue())}</NumberCell>,
      }),
      col.accessor('cost', {
        header: t('logistics.reports.runs.col.cost'),
        meta: { type: 'number', width: '120px' },
        cell: c => <NumberCell>{formatMoney(c.getValue(), { trimZeros: true })}</NumberCell>,
      }),
      col.accessor('savings', {
        header: t('logistics.reports.runs.col.savings'),
        meta: { type: 'number' },
        cell: c => {
          const run = c.row.original;
          return (
            <NumberCell>
              {t('logistics.reports.runs.savingsValue', {
                value: formatMoney(run.savings, { trimZeros: true }),
                share: pct(run.savings / (run.cost + run.savings)),
              })}
            </NumberCell>
          );
        },
      }),
      col.display({
        id: 'status',
        header: t('logistics.reports.runs.col.status'),
        meta: { type: 'status', width: '150px', mobile: 'trailing' },
        cell: () => (
          <StatusCell>
            <StatusChip tone='success' icon={CircleCheck} label={t('logistics.reports.runs.completed')} />
          </StatusCell>
        ),
      }),
    ],
    [t]
  );

  const hasData = !!report && report.trips > 0;
  const period = report?.to
    ? t('logistics.reports.periodRange', {
        month: months.long(month),
        from: '1',
        to: formatDayMonth(`${report.to}T12:00:00`),
      })
    : months.long(month);

  const exportCsv = () => {
    if (!report) return;
    toast.info(t('logistics.reports.exporting'));
    downloadCsv(
      `${t('logistics.reports.csvFile', { month })}.csv`,
      [
        t('logistics.reports.runs.col.run'),
        t('logistics.reports.runs.col.date'),
        t('logistics.reports.runs.col.trips'),
        t('logistics.reports.runs.col.shipments'),
        t('logistics.reports.runs.col.cost'),
        t('logistics.reports.runs.col.savings'),
      ],
      report.runsList.map(r => [r.number, r.date, r.trips, r.shipments, r.cost, r.savings])
    );
  };

  const kpiProps = { loading: query.isLoading, error: query.isError, onRetry: () => void query.refetch() };
  const pp = (value: number) =>
    t('logistics.reports.kpi.pp', { value: `${value > 0 ? '+' : ''}${formatNumber(value, { maximumFractionDigits: 1 })}` });


  return (
    <DashboardPage
      header={{
        title: t('logistics.reports.title'),
        subtitle: t('logistics.reports.subtitle', { period }),
        actions: (
          <>
            <FacetMenu
              label={t('logistics.reports.period')}
              icon={CalendarDays}
              align='end'
              value={month}
              onValueChange={v => v && setMonth(v)}
              options={monthOptions.map(m => ({ value: m, label: months.title(m) }))}
              renderTriggerLabel={o => o?.label ?? months.title(month)}
            />
            <Button variant='ghost' onClick={exportCsv} disabled={!hasData}>
              <Download aria-hidden />
              {t('logistics.reports.exportCsv')}
            </Button>
          </>
        ),
      }}
      above={
        report && hasData && report.savings === null ? (
          <Alert tone='warning' layout='banner'>
            <TriangleAlert aria-hidden />
            <AlertTitle>{t('logistics.reports.noDataTitle')}</AlertTitle>
            <AlertDescription>{t('logistics.reports.noDataBody')}</AlertDescription>
          </Alert>
        ) : undefined
      }
      kpiLabel={hasData || query.isLoading ? t('logistics.reports.kpi.label') : undefined}
      kpis={
        query.isError || query.isLoading || hasData ? (
          <>
            <KpiCard
              label={t('logistics.reports.kpi.savings')}
              icon={Banknote}
              {...kpiProps}
              value={report?.savings != null ? formatMoney(report.savings, { trimZeros: true }) : null}
              delta={
                report?.savingsShare != null
                  ? { value: pct(-report.savingsShare), direction: 'down', positive: true }
                  : undefined
              }
              comparison={
                report
                  ? t('logistics.reports.kpi.savingsComparison', {
                      runs: t('logistics.reports.kpi.runs', { count: report.runs }),
                      trips: t('logistics.common.trips', { count: report.trips }),
                    })
                  : undefined
              }
            />
            <KpiCard
              label={t('logistics.reports.kpi.savedKm')}
              icon={RouteIcon}
              {...kpiProps}
              value={report?.savedKm != null ? t('logistics.common.km', { value: formatNumber(report.savedKm) }) : null}
              delta={
                report?.savedKmShare != null
                  ? { value: pct(-report.savedKmShare), direction: 'down', positive: true }
                  : undefined
              }
              comparison={report?.savedKm != null ? t('logistics.reports.kpi.savedKmComparison') : undefined}
            />
            <KpiCard
              label={t('logistics.reports.kpi.fill')}
              icon={Boxes}
              {...kpiProps}
              value={report?.fill != null ? pct(report.fill) : null}
              delta={report?.fillDeltaPp != null ? { value: pp(report.fillDeltaPp), direction: 'up' } : undefined}
              comparison={
                report?.ldmFill != null
                  ? t('logistics.reports.kpi.fillComparison', {
                      ldm: pct(report.ldmFill),
                    })
                  : undefined
              }
            />
            <KpiCard
              label={t('logistics.reports.kpi.otif')}
              icon={CircleCheck}
              {...kpiProps}
              value={report?.otif != null ? pct(report.otif, 1) : null}
              delta={report?.otifDeltaPp != null ? { value: pp(report.otifDeltaPp), direction: 'up' } : undefined}
              comparison={report?.otif != null ? t('logistics.reports.kpi.otifComparison') : undefined}
            />
          </>
        ) : undefined
      }
      charts={
        hasData && report ? (
          <>
            <BarChartCard
              title={t('logistics.reports.cost.title')}
              description={t('logistics.reports.cost.subtitle')}
              data={report.costSeries.map(p => ({ month: months.short(p.month), plan: p.plan, solo: p.solo }))}
              categoryKey='month'
              series={[
                { key: 'plan', label: t('logistics.reports.cost.plan'), color: 1 },
                { key: 'solo', label: t('logistics.reports.cost.solo'), color: 2 },
              ]}
              valueFormatter={v => formatMoney(v, { trimZeros: true })}
              axisFormatter={v => (v === 0 ? '0' : `${formatNumber(v / 1000)} k`)}
            />
            <LineChartCard
              title={t('logistics.reports.emptyRuns.title')}
              description={t('logistics.reports.emptyRuns.subtitle')}
              data={report.emptySeries.map(p => ({ month: months.short(p.month), current: p.current, previous: p.previous }))}
              categoryKey='month'
              series={[
                { key: 'current', label: month.slice(0, 4), color: 1 },
                { key: 'previous', label: String(Number(month.slice(0, 4)) - 1), color: 2 },
              ]}
              valueFormatter={v => `${formatNumber(v)} %`}
              axisFormatter={v => `${formatNumber(v)} %`}
            />
          </>
        ) : undefined
      }
    >
      {query.isError ? null : !query.isLoading && !hasData ? (
        <StateFrame
          type='empty'
          icon={Inbox}
          title={t('logistics.reports.empty')}
          description={t('logistics.reports.emptyBody')}
        />
      ) : (
        <Section title={t('logistics.reports.runs.title')} contentClassName='pt-3'>
          <DataTable
            label={t('logistics.reports.runs.label')}
            columns={columns}
            data={report?.runsList ?? []}
            getRowId={r => r.id}
            loading={query.isLoading}
            loadingRows={4}
            onRowClick={openRun}
            empty={<EmptyState size='inline' icon={Inbox} title={t('logistics.reports.empty')} />}
          />
        </Section>
      )}
    </DashboardPage>
  );
}
