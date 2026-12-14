import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Clock, Inbox, ScanBarcode, TriangleAlert, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useFulfillmentOrdersQuery,
  type FulfillmentOrder,
  type FulfillmentStatus,
} from '@/api/warehouse';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { EmptyState } from '@/components/feedback/EmptyState';
import { StatusChip } from '@/components/status/StatusChip';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { buttonVariants } from '@/components/ui/button-variants';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatCountdown, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../shared/columns';
import { cutoffInfo, useNow } from '../shared/time';

import { deliveryLabel, FULFILLMENT_TABS, type FulfillmentTab } from './fulfillment-model';

const TAB_STATUSES: Record<FulfillmentTab, FulfillmentStatus[]> = {
  toPick: ['PAID', 'IN_PROCESSING'],
  picking: ['IN_PROCESSING'],
  ready: ['READY_FOR_PLANNING'],
};

const PAGE_SIZE = 20;
const col = createColumnHelper<FulfillmentOrder>();

export interface FulfillmentQueueScreenProps {
  tab: FulfillmentTab;
  onTabChange: (tab: FulfillmentTab) => void;
}

/** SCR-316 Do realizacji — `/supplier/orders?view=fulfillment` (84 SCR-316.01 row → SCR-317, .02 → SCR-318). */
export function FulfillmentQueueScreen({ tab, onTabChange }: FulfillmentQueueScreenProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useFulfillmentOrdersQuery();
  const now = useNow();
  const [page, setPage] = React.useState(1);

  const orders = React.useMemo(() => query.data ?? [], [query.data]);
  const byTab = (key: FulfillmentTab) => orders.filter(o => TAB_STATUSES[key].includes(o.status));
  const rows = byTab(tab).sort(
    (a, b) => a.cutoffAt.localeCompare(b.cutoffAt) || b.orderNumber.localeCompare(a.orderNumber)
  );
  const pageRows = rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);
  React.useEffect(() => setPage(1), [tab]);

  // Today's cut-off (14:00): the earliest cut-off of an order still to pick that falls today.
  const todayCutoff = orders
    .filter(o => o.status !== 'READY_FOR_PLANNING')
    .map(o => cutoffInfo(o.cutoffAt, now))
    .find(c => c.kind === 'today' || c.kind === 'passed');

  const open = (order: FulfillmentOrder) =>
    void navigate({ to: '/supplier/orders/$orderId/fulfillment', params: { orderId: order.id } });

  const columns: DataTableColumn<FulfillmentOrder>[] = staticColumns([
    col.accessor('orderNumber', {
      header: t('warehouse.fulfillment.columns.order'),
      meta: {
        label: t('warehouse.fulfillment.columns.order'),
        mobile: 'title',
        width: '186px',
        cellClassName: 'font-medium',
      },
    }),
    col.accessor('buyerName', {
      header: t('warehouse.fulfillment.columns.buyer'),
      meta: { label: t('warehouse.fulfillment.columns.buyer'), mobile: 'subtitle' },
      cell: info => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
    }),
    col.display({
      id: 'delivery',
      header: t('warehouse.fulfillment.columns.delivery'),
      meta: { label: t('warehouse.fulfillment.columns.delivery'), width: '200px' },
      cell: ({ row }) => (
        <TextCell>{deliveryLabel(row.original.deliveryStart, row.original.deliveryEnd)}</TextCell>
      ),
    }),
    col.display({
      id: 'items',
      header: t('warehouse.fulfillment.columns.items'),
      meta: { label: t('warehouse.fulfillment.columns.items'), width: '120px' },
      cell: ({ row }) => (
        <TextCell>
          {t('warehouse.fulfillment.itemsValue', {
            lines: row.original.lines.length,
            qty: formatNumber(row.original.lines.reduce((sum, l) => sum + l.quantity, 0)),
          })}
        </TextCell>
      ),
    }),
    col.accessor('weightKg', {
      header: t('warehouse.fulfillment.columns.weight'),
      meta: { type: 'number', label: t('warehouse.fulfillment.columns.weight'), width: '102px' },
      cell: info => (
        <NumberCell>
          {t('warehouse.common.kg', { value: formatNumber(info.getValue()) })}
        </NumberCell>
      ),
    }),
    col.accessor('status', {
      header: t('warehouse.fulfillment.columns.status'),
      meta: {
        type: 'status',
        label: t('warehouse.fulfillment.columns.status'),
        mobile: 'trailing',
        width: '200px',
      },
      cell: info => (
        <StatusCell>
          {info.getValue() === 'READY_FOR_PLANNING' ? (
            <StatusChip machine='shipment' status='READY_FOR_PLANNING' />
          ) : (
            <StatusChip machine='order' status={info.getValue() as 'PAID' | 'IN_PROCESSING'} />
          )}
        </StatusCell>
      ),
    }),
    col.display({
      id: 'cutoff',
      header: t('warehouse.fulfillment.columns.cutoff'),
      meta: {
        label: t('warehouse.fulfillment.columns.cutoff'),
        width: '130px',
        cellClassName: 'tabular-nums',
      },
      cell: ({ row }) => {
        if (row.original.status === 'READY_FOR_PLANNING') return '—';
        const c = cutoffInfo(row.original.cutoffAt, now);
        if (c.kind === 'today') return formatCountdown(c.remainingMs, { prefix: false });
        if (c.kind === 'passed') return t('warehouse.fulfillment.rolled');
        if (c.kind === 'tomorrow') return t('warehouse.fulfillment.tomorrow');
        return '—';
      },
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '52px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            {
              label: t('warehouse.fulfillment.openPicking'),
              icon: ScanBarcode,
              onSelect: () => open(row.original),
            },
          ]}
        />
      ),
    }),
  ]);

  return (
    <ListPage<FulfillmentOrder>
      header={{
        title: t('warehouse.fulfillment.title'),
        subtitle: t('warehouse.fulfillment.subtitle', {
          warehouse: orders[0]?.warehouseCode ?? 'SZC1',
        }),
        actions: (
          <Link to='/supplier/loading' className={buttonVariants({ variant: 'outline' })}>
            <Truck aria-hidden />
            {t('warehouse.fulfillment.loadingPlan')}
          </Link>
        ),
      }}
      above={
        <>
          {todayCutoff && rows.length > 0 && tab !== 'ready' ? (
            todayCutoff.kind === 'today' ? (
              <Alert tone='warning'>
                <TriangleAlert aria-hidden />
                <AlertTitle>
                  {t('warehouse.fulfillment.cutoff.beforeTitle', {
                    time: formatCutoffLeft(todayCutoff.remainingMs, t),
                  })}
                </AlertTitle>
                <AlertDescription>
                  {t('warehouse.fulfillment.cutoff.beforeDescription')}
                </AlertDescription>
              </Alert>
            ) : (
              <Alert tone='info' layout='banner'>
                <Clock aria-hidden />
                <AlertTitle>{t('warehouse.fulfillment.cutoff.afterTitle')}</AlertTitle>
                <AlertDescription>
                  {t('warehouse.fulfillment.cutoff.afterDescription')}
                </AlertDescription>
              </Alert>
            )
          ) : null}
          <Tabs value={tab} onValueChange={v => onTabChange(v as FulfillmentTab)}>
            <TabsList variant='line' aria-label={t('warehouse.fulfillment.tabsLabel')}>
              {FULFILLMENT_TABS.map(key => (
                <TabsTrigger key={key} value={key}>
                  {t(`warehouse.fulfillment.tabs.${key}`)}
                  <TabsCount>{query.isLoading ? '–' : byTab(key).length}</TabsCount>
                </TabsTrigger>
              ))}
            </TabsList>
          </Tabs>
        </>
      }
      table={{
        label: t('warehouse.fulfillment.tableLabel'),
        columns,
        data: pageRows,
        getRowId: o => o.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        empty: <EmptyState size='inline' icon={Inbox} title={t('warehouse.fulfillment.empty')} />,
        variant: rows.length === 0 && !query.isLoading && !query.isError ? 'plain' : 'card',
      }}
      pagination={
        rows.length > 0
          ? {
              page,
              pageSize: PAGE_SIZE,
              total: rows.length,
              onPageChange: setPage,
              itemLabel: t('warehouse.fulfillment.itemLabel'),
            }
          : undefined
      }
    />
  );
}

/** `2 godz. 18 min` (banner) — minute resolution, the table shows the seconds. */
function formatCutoffLeft(
  ms: number,
  t: (key: string, o?: Record<string, unknown>) => string
): string {
  const minutes = Math.max(0, Math.floor(ms / 60000));
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return h > 0
    ? t('warehouse.fulfillment.cutoff.hm', { h, m })
    : t('warehouse.fulfillment.cutoff.m', { m });
}
