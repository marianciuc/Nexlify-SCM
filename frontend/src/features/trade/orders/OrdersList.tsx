import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CircleDot, Eye, FileSearch, Plus, Truck, Users } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { PageResponse } from '@/api/trade';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, StatusCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import { useCan } from '@/lib/access';
import { formatDate, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../../warehouse/shared/columns';
import { CounterpartyPicker } from '../counterparties/CounterpartyPicker';
import { InvoiceStatusChip } from '../invoices/OrderInvoicingSection';
import { WrapCell } from '../trade-cells';
import { useTradeAccess } from '../TradeAccess';

import { orderMoney, OrderStatusChip } from './order-ui';

export const ORDERS_PAGE_SIZE = 20;

/** The fields both order lists show. */
export interface OrderRow {
  id: string;
  number: string | null;
  status: string;
  counterpartyId: string;
  counterpartyName: string;
  orderDate: string;
  totalNet?: number | null;
  totalGross?: number | null;
  lineCount: number;
  /** Sales orders only: NOT_INVOICED, PARTIALLY_INVOICED, INVOICED. */
  invoiceStatus?: string | null;
  /** Sales orders: own-fleet delivery (WS-6). */
  deliveryMode?: string | null;
  deliveryStatus?: string | null;
}

/** The statuses of an own-fleet delivery that still wait for the truck (the "Do dostawy" filter). */
export const TO_DELIVER = 'REQUESTED,READY,PLANNED,IN_TRANSIT';

export interface OrdersListProps<R extends OrderRow> {
  /** i18n scope: `trade.sales` or `trade.purchase`. */
  scope: 'trade.sales' | 'trade.purchase';
  statuses: readonly string[];
  /** The counterparty kind the filter offers. */
  kind: 'CUSTOMER' | 'SUPPLIER';
  canCreate: boolean;
  /** Sales orders: a column with the invoicing status (for those who read invoices). */
  showInvoiceStatus?: boolean;
  /** Sales orders: the delivery column and the "Do dostawy" filter (the Transport module is on). */
  showDelivery?: boolean;
  /** The expected issue / receipt date of the row. */
  expectedOf: (row: R) => string | null;
  useRows: (params: { status: string; counterpartyId: string; page: number; size: number; deliveryStatus?: string }) => {
    data?: PageResponse<R>;
    isLoading: boolean;
    isError: boolean;
    refetch: () => unknown;
  };
  openPath: (id: string) => string;
  newPath: string;
}

/** SCR-T06 / SCR-T08: filter by status and counterparty, paged, rows open the order. */
export function OrdersList<R extends OrderRow>({
  scope,
  statuses,
  kind,
  canCreate,
  showInvoiceStatus = false,
  showDelivery = false,
  expectedOf,
  useRows,
  openPath,
  newPath,
}: OrdersListProps<R>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { canSeePrices } = useTradeAccess();
  const invoiceColumn = useCan('invoice.read') && showInvoiceStatus;
  const [status, setStatus] = React.useState('');
  const [counterpartyId, setCounterpartyId] = React.useState('');
  const [counterpartyName, setCounterpartyName] = React.useState('');
  const [page, setPage] = React.useState(1);
  const [toDeliver, setToDeliver] = React.useState('');
  const query = useRows({
    status,
    counterpartyId,
    page: page - 1,
    size: ORDERS_PAGE_SIZE,
    ...(showDelivery && toDeliver ? { deliveryStatus: toDeliver } : {}),
  });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const col = React.useMemo(() => createColumnHelper<R>(), []);
  const open = (row: R) => void navigate({ to: openPath(row.id) });

  const columns: DataTableColumn<R>[] = staticColumns([
    col.accessor(r => r.number, {
      id: 'number',
      header: t(`${scope}.columns.number`),
      meta: { type: 'mono', label: t(`${scope}.columns.number`), width: '170px', mobile: 'title' },
      cell: info => (
        <MonoCell>{info.getValue() ?? <span className='text-muted-foreground'>{t(`${scope}.draftNumber`)}</span>}</MonoCell>
      ),
    }),
    col.accessor(r => r.counterpartyName, {
      id: 'counterpartyName',
      header: t(`${scope}.columns.counterparty`),
      meta: { label: t(`${scope}.columns.counterparty`), mobile: 'subtitle' },
      cell: info => <WrapCell>{info.getValue()}</WrapCell>,
    }),
    col.accessor(r => r.orderDate, {
      id: 'orderDate',
      header: t(`${scope}.columns.orderDate`),
      meta: { label: t(`${scope}.columns.orderDate`), width: '110px' },
      cell: info => formatDate(info.getValue()),
    }),
    col.display({
      id: 'expected',
      header: t(`${scope}.columns.expected`),
      meta: { label: t(`${scope}.columns.expected`), width: '120px' },
      cell: ({ row }) => {
        const date = expectedOf(row.original);
        return date ? formatDate(date) : null;
      },
    }),
    col.accessor(r => r.lineCount, {
      id: 'lineCount',
      header: t(`${scope}.columns.lines`),
      meta: { type: 'number', label: t(`${scope}.columns.lines`), width: '70px' },
      cell: info => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
    }),
    // price keys are absent for a plain operator: no column
    ...(canSeePrices
      ? [
          col.accessor(r => r.totalNet, {
      id: 'totalNet',
            header: t(`${scope}.columns.totalNet`),
            meta: { type: 'number', label: t(`${scope}.columns.totalNet`), width: '130px', mobile: 'trailing' },
            cell: info => <NumberCell>{orderMoney(info.getValue())}</NumberCell>,
          }),
          col.accessor(r => r.totalGross, {
      id: 'totalGross',
            header: t(`${scope}.columns.totalGross`),
            meta: { type: 'number', label: t(`${scope}.columns.totalGross`), width: '130px' },
            cell: info => <NumberCell>{orderMoney(info.getValue())}</NumberCell>,
          }),
        ]
      : []),
    col.accessor(r => r.status, {
      id: 'status',
      header: t(`${scope}.columns.status`),
      meta: { type: 'status', label: t(`${scope}.columns.status`), width: '150px' },
      cell: info => (
        <StatusCell>
          <OrderStatusChip status={info.getValue()} />
        </StatusCell>
      ),
    }),
    ...(invoiceColumn
      ? [
          col.accessor(r => r.invoiceStatus ?? null, {
            id: 'invoiceStatus',
            header: t('trade.invoices.orderStatus.column'),
            meta: { type: 'status', label: t('trade.invoices.orderStatus.column'), width: '170px' },
            cell: info => {
              const row = info.row.original;
              // the invoicing status means nothing for a draft or a cancelled order
              return row.status === 'DRAFT' || row.status === 'CANCELLED' ? null : (
                <StatusCell>
                  <InvoiceStatusChip status={info.getValue()} />
                </StatusCell>
              );
            },
          }),
        ]
      : []),
    ...(showDelivery
      ? [
          col.display({
            id: 'delivery',
            header: t('trade.delivery.column'),
            meta: { type: 'status', label: t('trade.delivery.column'), width: '150px' },
            cell: ({ row }) =>
              row.original.deliveryMode === 'OWN_FLEET' ? (
                <StatusCell>
                  <span className='inline-flex items-center gap-1.5 type-caption'>
                    <Truck className='size-3.5 text-muted-foreground' aria-hidden />
                    {t(`trade.delivery.status.${row.original.deliveryStatus ?? 'REQUESTED'}`)}
                  </span>
                </StatusCell>
              ) : null,
          }),
        ]
      : []),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell actions={[{ label: t(`${scope}.actions.open`), icon: Eye, onSelect: () => open(row.original) }]} />
      ),
    }),
  ]);

  const activeFilters: ActiveFilter[] = [
    ...(status
      ? [
          {
            id: 'status',
            label: `${t(`${scope}.filters.status`)}: ${t(`trade.orderStatus.${status}`)}`,
            onRemove: () => {
              setStatus('');
              setPage(1);
            },
          },
        ]
      : []),
    ...(counterpartyId
      ? [
          {
            id: 'counterparty',
            label: `${t(`${scope}.filters.counterparty`)}: ${counterpartyName || counterpartyId}`,
            onRemove: () => {
              setCounterpartyId('');
              setCounterpartyName('');
              setPage(1);
            },
          },
        ]
      : []),
  ];
  const hasFilters = activeFilters.length > 0 || Boolean(showDelivery && toDeliver);
  const clearAll = () => {
    setStatus('');
    setCounterpartyId('');
    setCounterpartyName('');
    setToDeliver('');
    setPage(1);
  };
  const add = (
    <Button onClick={() => void navigate({ to: newPath })}>
      <Plus aria-hidden />
      {t(`${scope}.add`)}
    </Button>
  );

  return (
    <ListPage<R>
      header={{
        title: t(`${scope}.title`),
        count: query.isLoading || query.isError ? undefined : formatNumber(total),
        subtitle: t(`${scope}.subtitle`),
        actions: canCreate ? add : undefined,
      }}
      filters={{
        filters: (
          <>
            <FacetMenu
              label={t(`${scope}.filters.status`)}
              icon={CircleDot}
              value={status}
              allLabel={t(`${scope}.filters.statusAll`)}
              options={statuses.map(s => ({ value: s, label: t(`trade.orderStatus.${s}`) }))}
              onValueChange={next => {
                setStatus(next);
                setPage(1);
              }}
            />
            {showDelivery ? (
              <FacetMenu
                label={t('trade.delivery.column')}
                icon={Truck}
                value={toDeliver}
                allLabel={t('trade.delivery.filterAll')}
                options={[{ value: TO_DELIVER, label: t('trade.delivery.filter') }]}
                onValueChange={next => {
                  setToDeliver(next);
                  setPage(1);
                }}
              />
            ) : null}
            <div className='flex min-w-64 max-w-sm items-center gap-2' role='group' aria-label={t(`${scope}.filters.counterparty`)}>
              <Users className='size-4 shrink-0 text-muted-foreground' aria-hidden />
              <div className='min-w-0 flex-1'>
                <CounterpartyPicker
                  value={counterpartyId || null}
                  kind={kind}
                  placeholder={t(`${scope}.filters.counterpartyAll`)}
                  aria-label={t(`${scope}.filters.counterparty`)}
                  onChange={c => {
                    setCounterpartyId(c?.id ?? '');
                    setCounterpartyName(c?.name ?? '');
                    setPage(1);
                  }}
                />
              </div>
            </div>
          </>
        ),
        activeFilters,
        onClearAll: clearAll,
        resultCount: hasFilters ? total : undefined,
      }}
      table={{
        label: t(`${scope}.tableLabel`),
        columns,
        data: rows,
        getRowId: r => r.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        empty: hasFilters ? (
          <EmptyState
            size='inline'
            icon={FileSearch}
            title={t(`${scope}.filteredEmpty`)}
            actions={
              <Button variant='outline' onClick={clearAll}>
                {t(`${scope}.clearFilters`)}
              </Button>
            }
          />
        ) : (
          <EmptyState
            size='inline'
            icon={FileSearch}
            title={t(`${scope}.empty.title`)}
            description={t(`${scope}.empty.description`)}
            actions={canCreate ? add : undefined}
          />
        ),
      }}
      pagination={
        total > ORDERS_PAGE_SIZE
          ? { page, pageSize: ORDERS_PAGE_SIZE, total, onPageChange: setPage, type: 'simple' }
          : undefined
      }
    />
  );
}
