import { Link, useNavigate } from '@tanstack/react-router';
import { Award, Clock, Gavel, Package, Percent, TriangleAlert, ArrowRightLeft } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useProfitReportQuery, useSellerLowStockQuery, useSellerSalesTrendQuery, useSellerScorecardQuery } from '@/api/analytics/seller-queries';
import { useSalesOrdersQuery } from '@/api/orders/sales-queries';
import type { SalesOrder } from '@/api/orders/sales-types';
import { useSellerBidsQuery, useSellerRfqBoardQuery } from '@/api/rfq/seller-queries';
import { BarChartCard } from '@/components/charts/BarChartCard';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { IconList, IconListItem } from '@/components/data/IconList';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { formatCompactAxis, formatDayMonth, formatMoney, formatMonthShort, formatNumber, formatTime, formatWeekdayDate } from '@/lib/format';
import { DashboardPage } from '@/patterns/DashboardPage';
import useAuthStore from '@/service/auth/auth-store';

import { pct, useCanSeeMoney } from '../common/sales';

const KPI_LINK = 'block rounded-xl transition-shadow hover:shadow-sm focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none [&>[data-slot=kpi-card]]:h-full';
const sameDay = (a: string, b: Date) => new Date(a).toDateString() === b.toDateString();

/** SCR-201 Pulpit sprzedaży. 84: .01 → SCR-316, .02 → SCR-217, .03 → SCR-302, .04 → SCR-222, .05 → SCR-227. */
export function SellerDashboardScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const money = useCanSeeMoney();
  const firstName = useAuthStore((s) => s.userData?.firstName) || 'Marek';
  const orders = useSalesOrdersQuery();
  const rfqs = useSellerRfqBoardQuery();
  const bids = useSellerBidsQuery();
  const profit = useProfitReportQuery('30d');
  const score = useSellerScorecardQuery();
  const lowStock = useSellerLowStockQuery();
  const trend = useSellerSalesTrendQuery();

  const now = new Date();
  const toFulfil = React.useMemo(() => (orders.data ?? []).filter((o) => o.stage === 'toPick' || o.stage === 'ready'), [orders.data]);
  const openRfqs = rfqs.data ?? [];
  const endingToday = openRfqs.filter((r) => sameDay(r.deadline, now)).length;
  const scorecard = score.data;
  const otif = scorecard?.components.find((c) => c.id === 'otif');
  const newSeller = scorecard ? scorecard.score === null : false;
  const scoreDelta = scorecard && scorecard.history.length > 1 ? scorecard.history.at(-1)!.current - scorecard.history.at(-2)!.current : 0;

  const columns = React.useMemo<DataTableColumn<SalesOrder>[]>(
    () => [
      { id: 'number', header: t('supplier.sales.home.today.order'), meta: { label: t('supplier.sales.home.today.order'), type: 'mono', mobile: 'title', width: '160px' }, cell: ({ row }) => row.original.number },
      { id: 'buyer', header: t('supplier.sales.home.today.buyer'), meta: { label: t('supplier.sales.home.today.buyer'), mobile: 'subtitle' }, cell: ({ row }) => <span className='block truncate'>{row.original.buyer.name}</span> },
      { id: 'lines', header: t('supplier.sales.home.today.lines'), meta: { label: t('supplier.sales.home.today.lines'), type: 'number', width: '80px' }, cell: ({ row }) => row.original.lines.length },
      { id: 'trip', header: t('supplier.sales.home.today.trip'), meta: { label: t('supplier.sales.home.today.trip'), width: '90px', headerClassName: 'pl-6', cellClassName: 'pl-6' }, cell: ({ row }) => row.original.pickupTrip ?? '—' },
      { id: 'status', header: t('supplier.sales.home.today.status'), meta: { label: t('supplier.sales.home.today.status'), width: '170px', mobile: 'trailing' }, cell: ({ row }) => <StatusChip machine='salesStage' status={row.original.stage} /> },
    ],
    [t],
  );

  return (
    <DashboardPage
      header={{
        title: t('supplier.sales.home.greeting', { name: firstName }),
        subtitle: t('supplier.sales.home.subtitle', { date: formatWeekdayDate(now) }),
      }}
      above={
        !money ? (
          <Notice tone='warning' layout='banner' title={t('supplier.sales.home.noFinance.title')}>
            {t('supplier.sales.home.noFinance.text')}
          </Notice>
        ) : newSeller ? (
          <Notice tone='warning' layout='banner' title={t('supplier.sales.home.newSeller.title')}>
            {t('supplier.sales.home.newSeller.text')}
          </Notice>
        ) : null
      }
      kpiLabel={t('supplier.sales.home.kpi.label')}
      kpis={
        <>
          <Link to='/supplier/orders' search={{ view: 'fulfillment' }} className={KPI_LINK}>
            <KpiCard
              label={t('supplier.sales.home.kpi.toFulfil')}
              icon={Package}
              loading={orders.isLoading}
              error={orders.isError}
              value={toFulfil.length}
              delta={{ value: '', direction: 'up' }}
              comparison={t('supplier.sales.home.kpi.cutoff')}
            />
          </Link>
          <Link to='/supplier/bids/board' className={KPI_LINK}>
            <KpiCard
              label={t('supplier.sales.home.kpi.rfqs')}
              icon={Gavel}
              loading={rfqs.isLoading}
              error={rfqs.isError}
              value={openRfqs.length}
              delta={{ value: '', direction: 'up' }}
              comparison={t('supplier.sales.home.kpi.endingToday', { count: endingToday })}
            />
          </Link>
          {money ? (
            <Link to='/supplier/profit' className={KPI_LINK}>
              <KpiCard
                label={t('supplier.sales.home.kpi.margin')}
                icon={Percent}
                loading={profit.isLoading}
                error={profit.isError}
                value={profit.data ? pct(profit.data.marginPct) : undefined}
                delta={profit.data ? { value: t('supplier.sales.home.kpi.pp', { value: formatNumber(profit.data.marginDeltaPp, { minimumFractionDigits: 1, maximumFractionDigits: 1 }) }), direction: 'up' } : undefined}
                comparison={profit.data ? t('supplier.sales.home.kpi.profit', { amount: formatMoney(Math.round(Number(profit.data.profit)), { trimZeros: true }) }) : undefined}
              />
            </Link>
          ) : null}
          <Link to='/supplier/scorecard' className={KPI_LINK}>
            <KpiCard
              label={t('supplier.sales.home.kpi.score')}
              icon={Award}
              loading={score.isLoading}
              error={score.isError}
              value={scorecard?.score != null ? t('supplier.sales.home.kpi.scoreValue', { score: scorecard.score }) : null}
              noDataText={t('supplier.sales.home.kpi.noScore')}
              delta={{ value: scoreDelta > 0 ? `+${scoreDelta}` : String(scoreDelta), direction: scoreDelta >= 0 ? 'up' : 'down' }}
              comparison={otif ? t('supplier.sales.home.kpi.otif', { value: pct(otif.valuePct, 0) }) : undefined}
            />
          </Link>
        </>
      }
    >
      <div className='grid min-w-0 grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_400px]'>
        <div className='flex min-w-0 flex-col gap-6'>
          <Section title={t('supplier.sales.home.today.title')} contentClassName='pt-3'>
            <DataTable
              label={t('supplier.sales.home.today.title')}
              columns={columns}
              data={toFulfil}
              getRowId={(o) => o.id}
              loading={orders.isLoading}
              error={orders.isError ? { onRetry: () => void orders.refetch() } : null}
              onRowClick={(o) => void navigate({ to: '/supplier/orders/$orderId', params: { orderId: o.id } })}
              empty={<EmptyState size='inline' title={t('supplier.sales.home.today.empty')} />}
            />
          </Section>
          <BarChartCard
            title={t('supplier.sales.home.chart.title')}
            description={t('supplier.sales.home.chart.description')}
            loading={trend.isLoading}
            error={trend.isError}
            onRetry={() => void trend.refetch()}
            data={(trend.data ?? []).map((p) => ({ month: formatMonthShort(p.label), net: p.net }))}
            categoryKey='month'
            series={[{ key: 'net', label: t('supplier.sales.home.chart.series'), color: 1 }]}
            valueFormatter={(v) => formatMoney(v)}
            axisFormatter={formatCompactAxis}
          />
        </div>
        <div className='flex min-w-0 flex-col gap-6'>
          <Section title={t('supplier.sales.home.lowStock.title')} contentClassName='py-1'>
            <IconList label={t('supplier.sales.home.lowStock.title')}>
              {(lowStock.data ?? []).map((item) => (
                <IconListItem truncate
                  key={item.offerId}
                  icon={Package}
                  href={item.kind === 'low' ? '/supplier/inventory/stock' : '/supplier/inventory/rebalance'}
                  title={item.productName}
                  caption={
                    item.kind === 'low'
                      ? t('supplier.sales.home.lowStock.low', { wh: item.warehouse, qty: formatNumber(item.available), point: item.reorderPoint })
                      : t('supplier.sales.home.lowStock.coverage', { wh: item.warehouse, days: item.coverageDays })
                  }
                  trailing={
                    item.kind === 'low' ? (
                      <StatusChip tone='danger' icon={TriangleAlert} label={t('supplier.sales.home.lowStock.lowChip')} />
                    ) : (
                      <StatusChip tone='warning' icon={ArrowRightLeft} label={t('supplier.sales.home.lowStock.rebalanceChip')} />
                    )
                  }
                />
              ))}
            </IconList>
          </Section>
          <Section title={t('supplier.sales.home.rfqs.title')} contentClassName='py-1'>
            {openRfqs.length === 0 && !rfqs.isLoading ? (
              <EmptyState size='inline' title={t('supplier.sales.home.rfqs.empty')} />
            ) : (
              <IconList label={t('supplier.sales.home.rfqs.title')}>
                {openRfqs.slice(0, 4).map((rfq) => {
                  const bid = (bids.data ?? []).find((b) => b.rfqId === rfq.id && b.status !== 'WITHDRAWN');
                  return (
                    <IconListItem truncate
                      key={rfq.id}
                      icon={Gavel}
                      href={`/supplier/bids/board/${encodeURIComponent(rfq.id)}`}
                      title={rfq.title}
                      caption={t('supplier.sales.home.rfqs.caption', {
                        buyer: rfq.buyerName,
                        deadline: sameDay(rfq.deadline, now) ? formatTime(rfq.deadline) : formatDayMonth(rfq.deadline),
                      })}
                      trailing={
                        bid && bid.status !== 'DRAFT' ? (
                          <StatusChip machine='bid' status={bid.status} />
                        ) : (
                          <StatusChip tone='warning' icon={Clock} label={t('supplier.sales.home.rfqs.noBid')} />
                        )
                      }
                    />
                  );
                })}
              </IconList>
            )}
          </Section>
        </div>
      </div>
    </DashboardPage>
  );
}
