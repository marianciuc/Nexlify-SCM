import { Link, useNavigate } from '@tanstack/react-router';
import { CircleDot, Download, ListFilter, Search } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isScenario } from '@/api/fixture-scenario';
import { isOrderPayable } from '@/api/orders/buyer-docs-fixtures';
import { usePurchaseOrdersQuery } from '@/api/orders/purchase-queries';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { OrderChainStrip, type OrderChainStage } from '@/components/domain/orders/OrderChainStrip';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { statusCodes } from '@/components/status/status-meta';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatDate, formatMoney, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';
import type { OrderStatus } from '@/types/scm-domain';

import { orderWindowLabel } from '../checkout/PlacedScreen';

const PAGE_SIZE = 20;
const DAY = 24 * 3600 * 1000;
type Tab = 'active' | 'delivered' | 'disputes' | 'cancelled' | 'all';
type Period = '7' | '30' | '90' | 'all';
const TABS: Tab[] = ['active', 'delivered', 'disputes', 'cancelled', 'all'];
const GROUPS: Record<Exclude<Tab, 'all'>, OrderStatus[]> = {
  active: [
    'DRAFT',
    'SUBMITTED',
    'RESERVED',
    'AWAITING_PAYMENT',
    'PAYMENT_FAILED',
    'PAID',
    'IN_PROCESSING',
    'SHIPPED',
  ],
  delivered: ['DELIVERED', 'COMPLETED'],
  disputes: ['DISPUTED'],
  cancelled: ['CANCELLED', 'CANCELLED_OUT_OF_STOCK'],
};
const inTab = (o: PurchaseOrder, tab: Tab) => tab === 'all' || GROUPS[tab].includes(o.status);
const statusKey = (o: PurchaseOrder) => (o.riskReview ? 'RISK_REVIEW' : o.status);
const needsAction = (o: PurchaseOrder) => isOrderPayable(o) || o.status === 'DELIVERED';
/** Order chain stages (signature strip): each groups the statuses of one link of the chain. */
const CHAIN: {
  key: string;
  code: string;
  tone: OrderChainStage['tone'];
  /** RAL code of the stage enamel (matches the tone's enamel). */
  ral: string;
  statuses: OrderStatus[];
}[] = [
  { key: 'submitted', code: '01', tone: 'info', ral: 'RAL 5015', statuses: ['SUBMITTED', 'RESERVED'] },
  { key: 'payment', code: '02', tone: 'warning', ral: 'RAL 1003', statuses: ['AWAITING_PAYMENT', 'PAYMENT_FAILED'] },
  { key: 'paid', code: '03', tone: 'success', ral: 'RAL 6024', statuses: ['PAID'] },
  { key: 'processing', code: '04', tone: 'progress', ral: 'RAL 4005', statuses: ['IN_PROCESSING'] },
  { key: 'shipped', code: '05', tone: 'progress', ral: 'RAL 2009', statuses: ['SHIPPED'] },
  { key: 'delivered', code: '06', tone: 'success', ral: 'RAL 6024', statuses: ['DELIVERED', 'COMPLETED'] },
];
const UPCOMING = new Set<OrderStatus>([
  'SUBMITTED',
  'RESERVED',
  'AWAITING_PAYMENT',
  'PAYMENT_FAILED',
  'PAID',
  'IN_PROCESSING',
  'SHIPPED',
]);

/**
 * SCR-107 Zamówienia (Figma 121:66591; E1 131:9028). Reads the purchase-order store, so checkout and RFQ-award
 * orders appear here. 84: .01 row → SCR-108, .02 status filter, .03 Eksport CSV (toast "Pobieranie…").
 */
export function OrdersListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = usePurchaseOrdersQuery();
  const [tab, setTab] = React.useState<Tab>('active');
  const [search, setSearch] = React.useState('');
  const [period, setPeriod] = React.useState<Period>('30');
  const [seller, setSeller] = React.useState('');
  const [status, setStatus] = React.useState('');
  const [view, setView] = React.useState<'all' | 'action'>('all');
  const [page, setPage] = React.useState(1);
  const [stage, setStage] = React.useState<string | null>(null);

  const orders = React.useMemo(
    () =>
      isScenario('empty')
        ? []
        : [...(query.data ?? [])].sort((a, b) => b.placedAt.localeCompare(a.placedAt)),
    [query.data]
  );
  const sellers = React.useMemo(
    () => [...new Set(orders.map(o => o.seller.name))].sort(),
    [orders]
  );

  const filtered = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    const from = period === 'all' ? 0 : Date.now() - Number(period) * DAY;
    return orders.filter(
      o =>
        (!q ||
          `${o.number} ${o.seller.name} ${o.lines.map(l => `${l.productName} ${l.gtin}`).join(' ')}`
            .toLowerCase()
            .includes(q)) &&
        Date.parse(o.placedAt) >= from &&
        (!seller || o.seller.name === seller) &&
        (!status || statusKey(o) === status) &&
        (view === 'all' || needsAction(o))
    );
  }, [orders, search, period, seller, status, view]);
  const stageStatuses = React.useMemo(
    () => CHAIN.find(c => c.key === stage)?.statuses ?? null,
    [stage]
  );
  const rows = React.useMemo(
    () => filtered.filter(o => (stageStatuses ? stageStatuses.includes(o.status) : inTab(o, tab))),
    [filtered, tab, stageStatuses]
  );
  const chainStages = React.useMemo<OrderChainStage[]>(
    () =>
      CHAIN.map(c => {
        const count = filtered.filter(o => c.statuses.includes(o.status)).length;
        return {
          key: c.key,
          code: c.code,
          tone: c.tone,
          ral: c.ral,
          label: t(`buyer.ordersList.chain.${c.key}`),
          count,
          state:
            count === 0
              ? 'idle'
              : c.tone === 'progress' || c.tone === 'warning'
                ? 'pending'
                : 'done',
        };
      }),
    [filtered, t]
  );
  const reset =
    <T,>(set: (v: T) => void) =>
    (v: T) => (set(v), setPage(1));

  const open = (o: PurchaseOrder, dialog?: string) =>
    navigate({
      to: '/buyer/orders/$orderId',
      params: { orderId: o.id },
      search: dialog ? { dialog } : {},
    });

  const columns = React.useMemo<DataTableColumn<PurchaseOrder>[]>(
    () => [
      {
        id: 'number',
        header: t('buyer.ordersList.table.order'),
        enableHiding: false,
        meta: {
          label: t('buyer.ordersList.table.order'),
          type: 'mono',
          mobile: 'title',
          width: '170px',
        },
        cell: ({ row }) => row.original.number,
      },
      {
        id: 'seller',
        header: t('buyer.ordersList.table.seller'),
        meta: { label: t('buyer.ordersList.table.seller'), mobile: 'subtitle' },
        cell: ({ row }) => <span className='block truncate'>{row.original.seller.name}</span>,
      },
      {
        id: 'date',
        header: t('buyer.ordersList.table.date'),
        meta: { label: t('buyer.ordersList.table.date'), width: '110px' },
        cell: ({ row }) => formatDate(row.original.placedAt),
      },
      {
        id: 'status',
        header: t('buyer.ordersList.table.status'),
        meta: {
          label: t('buyer.ordersList.table.status'),
          type: 'status',
          width: '170px',
          mobile: 'trailing',
        },
        cell: ({ row }) => <StatusChip machine='order' status={statusKey(row.original)} />,
      },
      {
        id: 'gross',
        header: t('buyer.ordersList.table.gross'),
        meta: { label: t('buyer.ordersList.table.gross'), type: 'number', width: '130px' },
        cell: ({ row }) => formatMoney(row.original.totalGross),
      },
      {
        id: 'paid',
        header: t('buyer.ordersList.table.paid'),
        meta: { label: t('buyer.ordersList.table.paid'), type: 'number', width: '130px' },
        cell: ({ row }) => formatMoney(row.original.paidGross),
      },
      {
        id: 'delivery',
        header: t('buyer.ordersList.table.delivery'),
        meta: {
          label: t('buyer.ordersList.table.delivery'),
          width: '160px',
          headerClassName: 'pl-6',
          cellClassName: 'pl-6',
        },
        cell: ({ row }) =>
          UPCOMING.has(row.original.status) &&
          (row.original.status === 'SHIPPED' ||
            Date.parse(row.original.window.end) > Date.now()) ? (
            <span className='block truncate'>{orderWindowLabel(row.original)}</span>
          ) : (
            EMPTY_VALUE
          ),
      },
      {
        id: 'actions',
        header: '',
        enableHiding: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const o = row.original;
          const actions: RowAction[] = [
            { label: t('buyer.ordersList.actions.open'), onSelect: () => open(o) },
          ];
          if (isOrderPayable(o))
            actions.push({
              label: t('buyer.ordersList.actions.pay'),
              onSelect: () => open(o, 'DLG-108'),
            });
          if (o.status === 'SHIPPED')
            actions.push({
              label: t('buyer.ordersList.actions.track'),
              onSelect: () => open(o, 'DRW-101'),
            });
          if (o.invoices[0])
            actions.push({
              label: t('buyer.ordersList.actions.invoices'),
              onSelect: () =>
                navigate({
                  to: '/buyer/invoices/$invoiceId',
                  params: { invoiceId: o.invoices[0]!.id },
                }),
            });
          if (o.dispute)
            actions.push({
              label: t('buyer.ordersList.actions.dispute'),
              onSelect: () =>
                navigate({
                  to: '/buyer/claims/$disputeId',
                  params: { disputeId: o.dispute!.number },
                }),
            });
          if (GROUPS.active.includes(o.status) && o.status !== 'SHIPPED')
            actions.push({
              label: t('buyer.ordersList.actions.cancel'),
              destructive: true,
              separated: true,
              onSelect: () => open(o, 'DLG-104'),
            });
          return <ActionsCell actions={actions} />;
        },
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t]
  );

  const exportCsv = () => {
    toast.info(t('buyer.ordersList.downloading'), { duration: 3000 });
    downloadCsv(
      `${t('buyer.ordersList.csvFile')}.csv`,
      [
        t('buyer.ordersList.table.order'),
        t('buyer.ordersList.table.seller'),
        t('buyer.ordersList.table.date'),
        t('buyer.ordersList.table.status'),
        t('buyer.ordersList.table.gross'),
        t('buyer.ordersList.table.paid'),
      ],
      rows.map(o => [
        o.number,
        o.seller.name,
        formatDate(o.placedAt),
        t(`status.order.${statusKey(o)}`),
        o.totalGross.replace('.', ','),
        o.paidGross.replace('.', ','),
      ])
    );
  };

  const noOrders = !query.isLoading && orders.length === 0;
  const toCatalog = (
    <Link to='/buyer/catalog' className={buttonVariants()}>
      <Search aria-hidden />
      {t('buyer.ordersList.toCatalog')}
    </Link>
  );
  const periodOptions = (['7', '30', '90', 'all'] as Period[]).map(p => ({
    value: p,
    label: t(`buyer.ordersList.filters.periods.${p}`),
  }));
  const statusOptions = statusCodes('order')
    .filter(s => s !== 'DRAFT')
    .map(s => ({ value: s, label: t(`status.order.${s}`) }));

  return (
    <ListPage
      header={{
        title: t('buyer.ordersList.title'),
        count: query.isLoading ? undefined : formatNumber(rows.length),
        subtitle: t('buyer.ordersList.subtitle'),
        actions: (
          <>
            <Button variant='outline' onClick={exportCsv} disabled={!rows.length}>
              <Download aria-hidden />
              {t('buyer.ordersList.exportCsv')}
            </Button>
            {/* Primary (signal yellow); the empty state carries its own copy, so it is hidden there. */}
            {noOrders ? null : toCatalog}
          </>
        ),
      }}
      above={
        <div className='flex flex-col gap-4'>
          {noOrders ? null : (
            <OrderChainStrip
              aria-label={t('buyer.ordersList.chain.label')}
              stages={chainStages}
              activeKey={stage ?? undefined}
              onSelect={key => {
                setStage(cur => (cur === key ? null : key));
                setPage(1);
              }}
            />
          )}
          <Tabs
            value={stage ? '' : tab}
            onValueChange={v => (setStage(null), reset(setTab)(v as Tab))}
          >
            <TabsList
              variant='line'
              aria-label={t('buyer.ordersList.tabs.label')}
              className='w-full justify-start border-b border-border'
            >
              {TABS.map(id => (
                <TabsTrigger key={id} value={id} className='flex-none'>
                  {t(`buyer.ordersList.tabs.${id}`)}
                  {id === 'active' && filtered.some(o => inTab(o, id)) ? (
                    <TabsCount>{filtered.filter(o => inTab(o, id)).length}</TabsCount>
                  ) : null}
                </TabsTrigger>
              ))}
            </TabsList>
          </Tabs>
        </div>
      }
      table={{
        label: t('buyer.ordersList.table.label'),
        columns,
        data: rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
        getRowId: o => o.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: o => void open(o),
        toolbar: table => (
          <FilterBar
            search={{
              value: search,
              onChange: reset(setSearch),
              placeholder: t('buyer.ordersList.search'),
            }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('buyer.ordersList.filters.period')}
                  options={periodOptions}
                  value={period}
                  onValueChange={v => reset(setPeriod)((v || 'all') as Period)}
                  renderTriggerLabel={o =>
                    t('buyer.ordersList.filters.periodValue', {
                      value: o?.label ?? t('buyer.ordersList.filters.periods.all'),
                    })
                  }
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('buyer.ordersList.filters.seller')}
                  allLabel={t('buyer.ordersList.filters.all')}
                  options={sellers.map(s => ({ value: s, label: s }))}
                  value={seller}
                  onValueChange={reset(setSeller)}
                  renderTriggerLabel={o =>
                    o
                      ? t('buyer.ordersList.filters.sellerValue', { value: o.label })
                      : t('buyer.ordersList.filters.seller')
                  }
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('buyer.ordersList.filters.status')}
                  allLabel={t('buyer.ordersList.filters.all')}
                  options={statusOptions}
                  value={status}
                  onValueChange={reset(setStatus)}
                  renderTriggerLabel={o =>
                    o
                      ? t('buyer.ordersList.filters.statusValue', { value: o.label })
                      : t('buyer.ordersList.filters.status')
                  }
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('buyer.ordersList.filters.view')}
                  options={[
                    { value: 'all', label: t('buyer.ordersList.filters.viewAll') },
                    { value: 'action', label: t('buyer.ordersList.filters.viewAction') },
                  ]}
                  value={view}
                  onValueChange={v => reset(setView)((v || 'all') as 'all' | 'action')}
                  renderTriggerLabel={o =>
                    t('buyer.ordersList.filters.viewValue', {
                      value: o?.label ?? t('buyer.ordersList.filters.viewAll'),
                    })
                  }
                />
                <DataTableColumnsMenu table={table} />
              </>
            }
          />
        ),
        empty: noOrders ? (
          <EmptyState
            size='page'
            title={t('buyer.ordersList.empty')}
            description={t('buyer.ordersList.emptyText')}
            actions={toCatalog}
          />
        ) : (
          <EmptyState size='inline' title={t('buyer.ordersList.emptyFiltered')} />
        ),
      }}
      pagination={
        rows.length > PAGE_SIZE
          ? {
              page,
              pageSize: PAGE_SIZE,
              total: rows.length,
              onPageChange: setPage,
              itemLabel: t('buyer.ordersList.itemLabel'),
            }
          : undefined
      }
    />
  );
}
