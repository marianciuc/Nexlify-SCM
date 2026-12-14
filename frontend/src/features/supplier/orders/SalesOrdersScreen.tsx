import { Link, useNavigate } from '@tanstack/react-router';
import { Download, Eye, ListFilter, Package, PackageOpen, TrendingUp } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { STAGE_TAB } from '@/api/orders/sales-fixtures';
import { useSalesOrdersQuery } from '@/api/orders/sales-queries';
import type { SalesOrder, SalesStage, SalesTab } from '@/api/orders/sales-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, type RowAction } from '@/components/data/DataTableCells';
import { ChoiceMenu, FacetFilter } from '@/components/data/FacetMenu';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatDate, formatMoney } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { useCanSeeMoney } from '../common/sales';

const PAGE_SIZE = 20;
const TABS: SalesTab[] = ['all', 'new', 'active', 'done', 'cancelled'];
const STAGES: SalesStage[] = ['risk', 'new', 'toPick', 'ready', 'shipped', 'delivered', 'completed', 'disputed', 'cancelled'];
/** "Widok: Wymaga działania" — stages where the seller or the warehouse has to act. */
const ACTION_STAGES = new Set<SalesStage>(['risk', 'new', 'toPick', 'disputed']);
type ReadyFilter = 'today' | 'tomorrow' | 'later';

const dayKey = (iso: string) => iso.slice(0, 10);
function readyBucket(iso: string | null): ReadyFilter | null {
  if (!iso) return null;
  const today = new Date();
  const tomorrow = new Date(today.getTime() + 86_400_000);
  if (dayKey(iso) <= dayKey(today.toISOString())) return 'today';
  if (dayKey(iso) === dayKey(tomorrow.toISOString())) return 'tomorrow';
  return 'later';
}

/** SCR-213 Zamówienia sprzedaży. 84: .01 row → SCR-214, .02 Do realizacji → SCR-316, .03 Eksport CSV. */
export function SalesOrdersScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const money = useCanSeeMoney();
  const query = useSalesOrdersQuery();
  const [tab, setTab] = React.useState<SalesTab>('all');
  const [search, setSearch] = React.useState('');
  const [ready, setReady] = React.useState<string[]>([]);
  const [buyers, setBuyers] = React.useState<string[]>([]);
  const [stages, setStages] = React.useState<string[]>([]);
  const [view, setView] = React.useState<'all' | 'action'>('all');
  const [page, setPage] = React.useState(1);

  const orders = React.useMemo(() => query.data ?? [], [query.data]);
  const counts = React.useMemo(() => {
    const c: Record<SalesTab, number> = { all: orders.length, new: 0, active: 0, done: 0, cancelled: 0 };
    for (const o of orders) c[STAGE_TAB[o.stage]] += 1;
    return c;
  }, [orders]);
  const toPick = orders.filter((o) => o.stage === 'toPick').length;
  const buyerOptions = React.useMemo(() => [...new Set(orders.map((o) => o.buyer.name))].sort(), [orders]);

  const rows = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    return orders.filter(
      (o) =>
        (tab === 'all' || STAGE_TAB[o.stage] === tab) &&
        (view === 'all' || ACTION_STAGES.has(o.stage)) &&
        (!q || `${o.number} ${o.buyer.name}`.toLowerCase().includes(q)) &&
        (!ready.length || ready.includes(readyBucket(o.readyBy) ?? '')) &&
        (!buyers.length || buyers.includes(o.buyer.name)) &&
        (!stages.length || stages.includes(o.stage)),
    );
  }, [orders, tab, view, search, ready, buyers, stages]);

  const open = React.useCallback(
    (o: SalesOrder) => void navigate({ to: '/supplier/orders/$orderId', params: { orderId: o.id } }),
    [navigate],
  );

  const columns = React.useMemo<DataTableColumn<SalesOrder>[]>(
    () => [
      {
        id: 'number',
        header: t('supplier.sales.orders.table.number'),
        meta: { label: t('supplier.sales.orders.table.number'), type: 'mono', mobile: 'title', width: '170px' },
        cell: ({ row }) => row.original.number,
      },
      {
        id: 'buyer',
        header: t('supplier.sales.orders.table.buyer'),
        meta: { label: t('supplier.sales.orders.table.buyer'), mobile: 'subtitle' },
        cell: ({ row }) => <span className='truncate'>{row.original.buyer.name}</span>,
      },
      {
        id: 'status',
        header: t('supplier.sales.orders.table.status'),
        meta: { label: t('supplier.sales.orders.table.status'), width: '190px', mobile: 'trailing' },
        cell: ({ row }) => <StatusChip machine='salesStage' status={row.original.stage} />,
      },
      {
        id: 'net',
        header: t('supplier.sales.orders.table.net'),
        meta: { label: t('supplier.sales.orders.table.net'), type: 'number', width: '130px' },
        cell: ({ row }) => formatMoney(row.original.goodsNet),
      },
      {
        id: 'ready',
        header: t('supplier.sales.orders.table.ready'),
        meta: { label: t('supplier.sales.orders.table.ready'), width: '120px', headerClassName: 'pl-6', cellClassName: 'pl-6' },
        cell: ({ row }) => (row.original.readyBy ? formatDate(row.original.readyBy) : EMPTY_VALUE),
      },
      {
        id: 'shipment',
        header: t('supplier.sales.orders.table.shipment'),
        meta: { label: t('supplier.sales.orders.table.shipment'), type: 'mono', width: '170px' },
        cell: ({ row }) => row.original.shipment?.number ?? EMPTY_VALUE,
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const o = row.original;
          const actions: RowAction[] = [{ label: t('supplier.sales.orders.open'), icon: Eye, onSelect: () => open(o) }];
          if (o.stage === 'toPick' || o.stage === 'ready') {
            actions.push({
              label: t('supplier.sales.orders.pick'),
              icon: PackageOpen,
              onSelect: () => void navigate({ to: '/supplier/orders/$orderId/fulfillment', params: { orderId: o.id } }),
            });
          }
          if (money && o.stage !== 'new' && o.stage !== 'risk' && o.stage !== 'cancelled') {
            actions.push({
              label: t('supplier.sales.orders.profit'),
              icon: TrendingUp,
              onSelect: () => void navigate({ to: '/supplier/profit/$orderId', params: { orderId: o.id } }),
            });
          }
          return <ActionsCell label={t('supplier.sales.common.more')} actions={actions} />;
        },
      },
    ],
    [t, open, navigate, money],
  );

  const exportCsv = () => {
    toast.info(t('supplier.sales.orders.downloading'));
    downloadCsv(
      'zamowienia-sprzedazy.csv',
      [
        t('supplier.sales.orders.table.number'),
        t('supplier.sales.orders.table.buyer'),
        t('supplier.sales.orders.table.status'),
        t('supplier.sales.orders.table.net'),
        t('supplier.sales.orders.table.ready'),
        t('supplier.sales.orders.table.shipment'),
      ],
      rows.map((o) => [o.number, o.buyer.name, t(`status.salesStage.${o.stage}`), o.goodsNet.replace('.', ','), o.readyBy ? formatDate(o.readyBy) : '', o.shipment?.number ?? '']),
    );
  };

  const filtered = Boolean(search || ready.length || buyers.length || stages.length || view !== 'all' || tab !== 'all');
  const empty = !query.isLoading && !query.isError && orders.length === 0;

  return (
    <ListPage
      header={{
        title: t('supplier.sales.orders.title'),
        subtitle: t('supplier.sales.orders.subtitle'),
        actions: (
          <>
            <Link to='/supplier/orders' search={{ view: 'fulfillment' }} className={buttonVariants({ variant: 'outline' })}>
              <Package aria-hidden />
              {t('supplier.sales.orders.toFulfil', { count: toPick })}
            </Link>
            <Button variant='outline' onClick={exportCsv} disabled={!rows.length}>
              <Download aria-hidden />
              {t('supplier.sales.orders.export')}
            </Button>
          </>
        ),
      }}
      above={
        empty ? null : (
          <Tabs value={tab} onValueChange={(v) => (setTab(v as SalesTab), setPage(1))}>
            <TabsList variant='line' aria-label={t('supplier.sales.orders.tabs.label')}>
              {TABS.map((key) => (
                <TabsTrigger key={key} value={key}>
                  {t(`supplier.sales.orders.tabs.${key}`)}
                  {counts[key] ? <TabsCount>{counts[key]}</TabsCount> : null}
                </TabsTrigger>
              ))}
            </TabsList>
          </Tabs>
        )
      }
      filters={
        empty
          ? undefined
          : {
              search: { value: search, onChange: (v) => (setSearch(v), setPage(1)), placeholder: t('supplier.sales.orders.search') },
              filters: (
                <>
                  <FacetFilter
                    label={t('supplier.sales.orders.filters.ready')}
                    options={(['today', 'tomorrow', 'later'] as const).map((v) => ({ value: v, label: t(`supplier.sales.orders.filters.readyOptions.${v}`) }))}
                    selected={ready}
                    onChange={(v) => (setReady(v), setPage(1))}
                  />
                  <FacetFilter
                    label={t('supplier.sales.orders.filters.buyer')}
                    options={buyerOptions.map((b) => ({ value: b, label: b }))}
                    selected={buyers}
                    onChange={(v) => (setBuyers(v), setPage(1))}
                  />
                  <FacetFilter
                    label={t('supplier.sales.orders.filters.status')}
                    options={STAGES.map((s) => ({ value: s, label: t(`status.salesStage.${s}`) }))}
                    selected={stages}
                    onChange={(v) => (setStages(v), setPage(1))}
                  />
                </>
              ),
              trailing: (
                <ChoiceMenu
                  trigger={
                    <Button variant='ghost'>
                      <ListFilter aria-hidden />
                      {t('supplier.sales.orders.view', { view: t(`supplier.sales.orders.views.${view}`) })}
                    </Button>
                  }
                  options={(['all', 'action'] as const).map((v) => ({ value: v, label: t(`supplier.sales.orders.views.${v}`) }))}
                  value={view}
                  onChange={(v) => (setView(v as 'all' | 'action'), setPage(1))}
                />
              ),
            }
      }
      table={{
        label: t('supplier.sales.orders.table.label'),
        columns,
        data: rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
        getRowId: (o) => o.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        showColumnsMenu: !empty,
        empty: filtered && !empty ? (
          <EmptyState size='inline' title={t('supplier.sales.orders.emptyFiltered')} />
        ) : (
          <EmptyState size='page' title={t('supplier.sales.orders.empty')} description={t('supplier.sales.orders.emptyText')} />
        ),
      }}
      pagination={rows.length > PAGE_SIZE ? { page, pageSize: PAGE_SIZE, total: rows.length, onPageChange: setPage, itemLabel: t('supplier.sales.orders.itemLabel') } : undefined}
    />
  );
}
