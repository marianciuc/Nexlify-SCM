import { Link, useNavigate } from '@tanstack/react-router';
import { AlarmClock, Banknote, Calendar, CreditCard, Gavel, PackageCheck, Receipt, Search, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { useBuyerAnalyticsQuery, useBuyerInvoicesQuery } from '@/api/orders/buyer-docs-queries';
import type { BuyerDashboardAnalytics, DashboardPeriod } from '@/api/orders/buyer-docs-types';
import { BUYER_COMPANY } from '@/api/orders/purchase-fixtures';
import { usePurchaseOrdersQuery } from '@/api/orders/purchase-queries';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import { useBuyerRfqsQuery } from '@/api/rfq';
import { BarChartCard } from '@/components/charts/BarChartCard';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { FacetMenu } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { buttonVariants } from '@/components/ui/button-variants';
import { useCan } from '@/lib/access/use-can';
import { daysSince, formatDayMonth, formatDelta, formatMoney, formatMonthName, formatNumber, formatThousands } from '@/lib/format';
import { DashboardPage } from '@/patterns/DashboardPage';
import useAuthStore from '@/service/auth/auth-store';

import { orderWindowLabel } from '../checkout/PlacedScreen';
import { isOpenInvoice, KPI_LINK } from '../invoices/shared';
import { DISPUTE_WINDOW_MS } from '../order/DisputeDialog';

import { AttentionList, type AttentionItem } from './AttentionList';

const PERIODS: DashboardPeriod[] = ['7', '30', '90'];

/**
 * SCR-101 Pulpit zakupów (Figma 103:9288; E1 131:2733, S1 131:2980). 84: .01 period, .02 Do zapłaty → SCR-109,
 * .03 W drodze → SCR-107, .04 savings breakdown, .05 → SCR-102. `?scenario=empty|noData` in fixture mode.
 */
export function BuyerDashboardScreen() {
  const { t } = useTranslation();
  const firstName = useAuthStore((s) => s.userData?.firstName) || 'Anna';
  const companyName = useAuthStore((s) => s.userData?.companyName) || (fixturesEnabled() ? BUYER_COMPANY : '');
  const [period, setPeriod] = React.useState<DashboardPeriod>('30');
  const [showSavings, setShowSavings] = React.useState(false);
  const orders = usePurchaseOrdersQuery();
  const invoices = useBuyerInvoicesQuery();
  const analytics = useBuyerAnalyticsQuery(period);
  const canRfq = useCan('route:/buyer/requests');
  const rfqs = useBuyerRfqsQuery({ enabled: canRfq });

  const a = analytics.data;
  const open = (invoices.data ?? []).filter(isOpenInvoice);
  const overdue = open.filter((i) => i.status === 'OVERDUE');
  const toPay = open.reduce((s, i) => s + Number(i.balance), 0);
  const shipped = (orders.data ?? []).filter((o) => o.status === 'SHIPPED').sort((x, y) => x.window.start.localeCompare(y.window.start));

  const toCatalog = (
    <Link to='/buyer/catalog' className={buttonVariants()}>
      <Search aria-hidden />
      {t('buyer.dashboard.toCatalog')}
    </Link>
  );
  const header = {
    title: t('buyer.dashboard.title', { name: firstName }),
    subtitle: t('buyer.dashboard.subtitle', { company: companyName, days: period }),
    actions: (
      <>
        <FacetMenu
          label={t('buyer.dashboard.period')}
          icon={Calendar}
          align='end'
          options={PERIODS.map((p) => ({ value: p, label: t('buyer.dashboard.periodValue', { days: p }) }))}
          value={period}
          onValueChange={(v) => setPeriod((v || '30') as DashboardPeriod)}
          renderTriggerLabel={() => t('buyer.dashboard.periodValue', { days: period })}
        />
        {toCatalog}
      </>
    ),
  };

  if (a?.empty) {
    return (
      <DashboardPage header={header}>
        <EmptyState size='page' title={t('buyer.dashboard.empty.title')} description={t('buyer.dashboard.empty.description')} />
      </DashboardPage>
    );
  }

  const noData = a ? a.otifPct === null && a.savings === null : false;
  const attention: AttentionItem[] = [
      ...overdue.map<AttentionItem>((i) => ({
        id: `inv-${i.id}`,
        icon: Receipt,
        title: t('buyer.dashboard.attention.overdue'),
        description: `${i.number} · ${i.issuer.name} · ${formatMoney(i.balance)}`,
        chip: <StatusChip tone='danger' icon={AlarmClock} label={t('buyer.dashboard.attention.days', { count: i.dueAt ? daysSince(i.dueAt) : 0 })} />,
        link: { to: '/buyer/invoices/$invoiceId', params: { invoiceId: i.id } },
      })),
      ...(rfqs.data ?? [])
        .filter((r) => r.status === 'CLOSED' || r.status === 'NEGOTIATING')
        .map<AttentionItem>((r) => ({
          id: `rfq-${r.id}`,
          icon: Gavel,
          title: t('buyer.dashboard.attention.rfq'),
          description: t('buyer.dashboard.attention.rfqMeta', { number: r.number, bids: t('buyer.rfq.common.bids', { count: r.bids.length }) }),
          chip: <StatusChip tone='warning' icon={Gavel} label={t('buyer.dashboard.attention.decision')} />,
          link: { to: '/buyer/requests/$requestId/compare', params: { requestId: r.number } },
        })),
      ...(orders.data ?? [])
        .filter((o) => o.status === 'DELIVERED')
        .map<AttentionItem>((o) => {
          const delivered = o.shipment?.deliveredAt ?? o.placedAt;
          return {
            id: `ord-${o.id}`,
            icon: PackageCheck,
            title: t('buyer.dashboard.attention.confirm'),
            description: t('buyer.dashboard.attention.confirmMeta', { number: o.number, date: formatDayMonth(delivered) }),
            chip: (
              <StatusChip tone='info' icon={PackageCheck} label={t('buyer.dashboard.attention.until', { date: formatDayMonth(Date.parse(delivered) + DISPUTE_WINDOW_MS) })} />
            ),
            link: { to: '/buyer/orders/$orderId', params: { orderId: o.id }, search: { dialog: 'DLG-105' } },
          };
        }),
    ].slice(0, 5);

  const kpiLoading = analytics.isLoading;

  return (
    <DashboardPage
      header={header}
      above={noData ? <Notice align='center' tone='warning' title={t('buyer.dashboard.noDataBanner.title')} description={t('buyer.dashboard.noDataBanner.description')} /> : null}
      kpiLabel={t('buyer.dashboard.kpi.label')}
      kpis={
        <>
          <Link to='/buyer/invoices' className={KPI_LINK}>
            <KpiCard
              label={t('buyer.dashboard.kpi.toPay')}
              icon={CreditCard}
              loading={invoices.isLoading}
              error={invoices.isError}
              onRetry={() => void invoices.refetch()}
              value={formatMoney(toPay.toFixed(2))}
              delta={{ value: '', direction: 'up' }}
              comparison={
                overdue.length
                  ? t('buyer.dashboard.kpi.invoicesOverdue', { count: open.length, overdue: overdue.length })
                  : t('buyer.dashboard.kpi.invoices', { count: open.length })
              }
            />
          </Link>
          <Link to='/buyer/orders' className={KPI_LINK}>
            <KpiCard
              label={t('buyer.dashboard.kpi.inTransit')}
              icon={Truck}
              loading={orders.isLoading}
              error={orders.isError}
              onRetry={() => void orders.refetch()}
              value={shipped.length}
              delta={{ value: '', direction: 'up' }}
              comparison={shipped[0] ? t('buyer.dashboard.kpi.nextDelivery', { window: orderWindowLabel(shipped[0]) }) : t('buyer.dashboard.kpi.inTransitNone')}
            />
          </Link>
          <button
            type='button'
            className={KPI_LINK}
            aria-expanded={showSavings}
            aria-controls='buyer-savings'
            aria-label={t('buyer.dashboard.kpi.savingsToggle')}
            onClick={() => setShowSavings((v) => !v)}
          >
            <KpiCard
              label={t('buyer.dashboard.kpi.savings')}
              icon={Banknote}
              loading={kpiLoading}
              error={analytics.isError}
              value={a?.savings ? formatMoney(a.savings) : null}
              delta={a?.savingsDeltaPct != null ? { value: formatDelta(a.savingsDeltaPct), direction: a.savingsDeltaPct >= 0 ? 'up' : 'down' } : undefined}
              comparison={t('buyer.dashboard.kpi.savingsHint')}
              noDataText={t('buyer.dashboard.kpi.noData')}
            />
          </button>
          <KpiCard
            label={t('buyer.dashboard.kpi.otif')}
            icon={PackageCheck}
            loading={kpiLoading}
            error={analytics.isError}
            onRetry={() => void analytics.refetch()}
            value={a?.otifPct != null ? `${formatNumber(a.otifPct)}\u00a0%` : null}
            delta={{ value: '', direction: 'up' }}
            comparison={a ? t('buyer.dashboard.kpi.otifHint', { onTime: a.otifOnTime, total: a.otifTotal }) : null}
            noDataText={t('buyer.dashboard.kpi.noData')}
          />
        </>
      }
    >
      {showSavings && a ? <SavingsBreakdown analytics={a} /> : null}
      <div className='grid min-w-0 gap-6 lg:grid-cols-[minmax(0,1fr)_400px]'>
        <div className='flex min-w-0 flex-col gap-6'>
          <BarChartCard
            title={t('buyer.dashboard.chart.title')}
            description={t('buyer.dashboard.chart.description')}
            loading={analytics.isLoading}
            error={analytics.isError}
            onRetry={() => void analytics.refetch()}
            data={(a?.months ?? []).map((m) => ({ month: formatMonthName(m.month, 'short'), value: m.value }))}
            categoryKey='month'
            series={[{ key: 'value', label: t('buyer.dashboard.chart.series'), color: 1 }]}
            axisFormatter={formatThousands}
            valueFormatter={(v) => formatMoney(v, { trimZeros: true })}
          />
          <RecentOrders orders={orders.data ?? []} loading={orders.isLoading} />
        </div>
        <div className='flex min-w-0 flex-col gap-6'>
          <Section title={t('buyer.dashboard.attention.title')} contentClassName='pt-1'>
            {attention.length ? (
              <AttentionList label={t('buyer.dashboard.attention.title')} items={attention} />
            ) : (
              <p className='type-body text-muted-foreground'>{t('buyer.dashboard.attention.empty')}</p>
            )}
          </Section>
          <LeadTime analytics={a} />
        </div>
      </div>
    </DashboardPage>
  );
}

function SavingsBreakdown({ analytics }: { analytics: BuyerDashboardAnalytics }) {
  const { t } = useTranslation();
  const rows = analytics.savingsByOrder;
  const columns = React.useMemo<DataTableColumn<(typeof rows)[number]>[]>(
    () => [
      { id: 'order', header: t('buyer.dashboard.savings.order'), meta: { label: t('buyer.dashboard.savings.order'), type: 'mono', mobile: 'title', width: '200px' }, cell: ({ row }) => row.original.orderNumber },
      { id: 'seller', header: t('buyer.dashboard.savings.seller'), meta: { label: t('buyer.dashboard.savings.seller'), mobile: 'subtitle' }, cell: ({ row }) => row.original.sellerName },
      {
        id: 'savings',
        header: t('buyer.dashboard.savings.value'),
        meta: { label: t('buyer.dashboard.savings.value'), type: 'number', mobile: 'trailing', width: '160px' },
        cell: ({ row }) => formatMoney(row.original.savings),
      },
    ],
    [t]
  );
  return (
    <Section id='buyer-savings' title={t('buyer.dashboard.savings.title')} description={t('buyer.dashboard.savings.description')} flush>
      <DataTable
        variant='plain'
        label={t('buyer.dashboard.savings.title')}
        columns={columns}
        data={rows}
        getRowId={(r) => r.orderId}
        empty={<EmptyState size='inline' title={t('buyer.dashboard.savings.empty')} />}
      />
    </Section>
  );
}

function RecentOrders({ orders, loading }: { orders: PurchaseOrder[]; loading: boolean }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const rows = React.useMemo(() => [...orders].sort((a, b) => b.placedAt.localeCompare(a.placedAt)).slice(0, 3), [orders]);
  const columns = React.useMemo<DataTableColumn<PurchaseOrder>[]>(
    () => [
      { id: 'number', header: t('buyer.dashboard.recent.order'), meta: { label: t('buyer.dashboard.recent.order'), type: 'mono', mobile: 'title', width: '170px' }, cell: ({ row }) => row.original.number },
      {
        id: 'seller',
        header: t('buyer.dashboard.recent.seller'),
        meta: { label: t('buyer.dashboard.recent.seller'), mobile: 'subtitle' },
        cell: ({ row }) => <span className='block truncate'>{row.original.seller.name}</span>,
      },
      {
        id: 'gross',
        header: t('buyer.dashboard.recent.gross'),
        meta: { label: t('buyer.dashboard.recent.gross'), type: 'number', width: '140px' },
        cell: ({ row }) => formatMoney(row.original.totalGross),
      },
      {
        id: 'status',
        header: t('buyer.dashboard.recent.status'),
        meta: { label: t('buyer.dashboard.recent.status'), type: 'status', width: '160px', mobile: 'trailing' },
        cell: ({ row }) => <StatusChip machine='order' status={row.original.riskReview ? 'RISK_REVIEW' : row.original.status} />,
      },
    ],
    [t]
  );
  return (
    <Section
      title={t('buyer.dashboard.recent.title')}
      actions={
        <Link to='/buyer/orders' className={buttonVariants({ variant: 'link', size: 'sm' })}>
          {t('buyer.dashboard.recent.all')}
        </Link>
      }
    >
      <DataTable label={t('buyer.dashboard.recent.title')} columns={columns} data={rows} loading={loading} loadingRows={3} getRowId={(o) => o.id} onRowClick={(o) => void navigate({ to: '/buyer/orders/$orderId', params: { orderId: o.id } })} />
    </Section>
  );
}

function LeadTime({ analytics }: { analytics: BuyerDashboardAnalytics | undefined }) {
  const { t } = useTranslation();
  const days = (v: number) => t('buyer.dashboard.lead.days', { value: formatNumber(v, { maximumFractionDigits: 1 }) });
  const noData = t('buyer.dashboard.lead.noData');
  return (
    <Section title={t('buyer.dashboard.lead.title')}>
      <KeyValueList
        items={[
          { id: 'avg', label: t('buyer.dashboard.lead.average'), value: analytics?.leadTimeDays != null ? days(analytics.leadTimeDays) : noData },
          {
            id: 'fastest',
            label: t('buyer.dashboard.lead.fastest'),
            value: analytics?.fastestSeller ? t('buyer.dashboard.lead.value', { seller: analytics.fastestSeller.name, days: days(analytics.fastestSeller.days) }) : noData,
          },
          ...(analytics?.noDataSellers ?? []).map((s) => ({ id: s, label: t('buyer.dashboard.lead.seller', { seller: s }), value: <span className='text-muted-foreground'>{noData}</span> })),
        ]}
      />
    </Section>
  );
}
