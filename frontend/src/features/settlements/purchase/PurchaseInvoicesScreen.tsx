import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CircleDot, Eye, FileInput, FileSearch, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePurchaseInvoices } from '@/api/billing/purchase-invoices';
import type { PurchaseInvoiceSummary } from '@/api/billing/settlements-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, NumberCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { DatePicker } from '@/components/forms/DatePicker';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Switch } from '@/components/ui/switch';
import { CounterpartyPicker } from '@/features/trade/counterparties/CounterpartyPicker';
import { useCan } from '@/lib/access';
import { formatDate, formatMoney, formatNumber, fromIsoDay, toIsoDay } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { WrapCell } from '../../trade/trade-cells';
import { staticColumns } from '../../warehouse/shared/columns';
import { FINANCE_PATHS } from '../finance-paths';

import { PaymentStatusChip } from './PaymentStatusChip';
import { hasPurchaseFilter, PAYMENT_STATUS_FILTERS, PURCHASE_PAGE_SIZE, purchaseFilterOf, type PurchaseSearch } from './purchase-search';
import { PurchaseInvoiceDialog } from './PurchaseInvoiceDialog';

export interface PurchaseInvoicesScreenProps {
  /** The filters and page as they are in the URL. */
  search: PurchaseSearch;
  onSearchChange: (next: PurchaseSearch) => void;
}

const compact = (search: PurchaseSearch): PurchaseSearch =>
  Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined && v !== '' && v !== false)) as PurchaseSearch;

/** SCR-F07 Faktury zakupu: the supplier invoices with payment status and overdue filters; "Zarejestruj fakturę" for `payables.manage`. */
export function PurchaseInvoicesScreen({ search, onSearchChange }: PurchaseInvoicesScreenProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const canManage = useCan('payables.manage');
  const [registering, setRegistering] = React.useState(false);
  const page = search.page ?? 1;
  const query = usePurchaseInvoices({ ...purchaseFilterOf(search), page: page - 1, size: PURCHASE_PAGE_SIZE });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const filtered = hasPurchaseFilter(search);
  const col = React.useMemo(() => createColumnHelper<PurchaseInvoiceSummary>(), []);
  const open = (row: PurchaseInvoiceSummary) => void navigate({ to: FINANCE_PATHS.purchaseInvoice(row.id) });
  const change = (patch: Partial<PurchaseSearch>) => onSearchChange(compact({ ...search, ...patch, page: undefined }));
  const clearAll = () => onSearchChange({});

  const columns: DataTableColumn<PurchaseInvoiceSummary>[] = staticColumns([
    col.accessor(r => r.number, {
      id: 'number',
      header: t('settlement.purchase.columns.number'),
      meta: { type: 'mono', label: t('settlement.purchase.columns.number'), width: '190px', mobile: 'title' },
      cell: ({ row }) => (
        <span className='flex min-w-0 flex-col items-start gap-1'>
          <Link to={FINANCE_PATHS.purchaseInvoice(row.original.id)} className={`type-mono hover:underline ${row.original.status === 'CANCELLED' ? 'text-muted-foreground line-through' : 'text-primary'}`} onClick={event => event.stopPropagation()}>
            {row.original.number}
          </Link>
          {row.original.kind === 'CORRECTION' ? <span className='type-caption text-muted-foreground'>{t('settlement.purchase.kind.CORRECTION')}</span> : null}
          {row.original.status === 'CANCELLED' ? <StatusChip tone='danger' label={t('settlement.purchase.status.CANCELLED')} /> : null}
        </span>
      ),
    }),
    col.accessor(r => r.counterpartyName, {
      id: 'supplier',
      header: t('settlement.purchase.columns.supplier'),
      meta: { label: t('settlement.purchase.columns.supplier'), width: '240px', mobile: 'subtitle' },
      cell: ({ row }) => <WrapCell secondary={row.original.purchaseOrderNumber ? t('settlement.purchase.columns.order', { number: row.original.purchaseOrderNumber }) : undefined}>{row.original.counterpartyName}</WrapCell>,
    }),
    col.accessor(r => r.issueDate, {
      id: 'issued',
      header: t('settlement.purchase.columns.issued'),
      meta: { label: t('settlement.purchase.columns.issued'), width: '110px' },
      cell: info => formatDate(info.getValue()),
    }),
    col.accessor(r => r.dueDate ?? '', {
      id: 'due',
      header: t('settlement.purchase.columns.due'),
      meta: { label: t('settlement.purchase.columns.due'), width: '130px' },
      cell: ({ row }) => (
        <span className='flex flex-col'>
          {row.original.dueDate ? formatDate(row.original.dueDate) : '—'}
          {(row.original.daysOverdue ?? 0) > 0 ? <span className='type-caption text-status-danger-fg'>{t('settlement.purchase.overdueDays', { days: t('settlement.days', { count: row.original.daysOverdue! }) })}</span> : null}
        </span>
      ),
    }),
    col.accessor(r => r.payable, {
      id: 'payable',
      header: t('settlement.purchase.columns.payable'),
      meta: { type: 'number', label: t('settlement.purchase.columns.payable'), width: '120px' },
      cell: ({ row }) => <NumberCell>{formatMoney(row.original.kind === 'CORRECTION' ? row.original.gross : row.original.payable)}</NumberCell>,
    }),
    col.accessor(r => r.open, {
      id: 'open',
      header: t('settlement.purchase.columns.open'),
      meta: { type: 'number', label: t('settlement.purchase.columns.open'), width: '120px', mobile: 'trailing' },
      cell: ({ row }) => (row.original.kind === 'CORRECTION' || row.original.status === 'CANCELLED' ? <NumberCell className='text-muted-foreground'>—</NumberCell> : <NumberCell>{formatMoney(row.original.open)}</NumberCell>),
    }),
    col.accessor(r => r.paymentStatus, {
      id: 'payment',
      header: t('settlement.purchase.columns.payment'),
      meta: { label: t('settlement.purchase.columns.payment'), width: '140px' },
      cell: ({ row }) => <PaymentStatusChip status={row.original.paymentStatus} overdue={(row.original.daysOverdue ?? 0) > 0} />,
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => <ActionsCell actions={[{ label: t('settlement.purchase.open'), icon: Eye, onSelect: () => open(row.original) }]} />,
    }),
  ]);

  const activeFilters: ActiveFilter[] = [
    ...(search.paymentStatus ? [{ id: 'status', label: `${t('settlement.purchase.filters.payment')}: ${t(`settlement.paymentStatus.${search.paymentStatus}`)}`, onRemove: () => change({ paymentStatus: undefined }) }] : []),
    ...(search.overdue ? [{ id: 'overdue', label: t('settlement.purchase.filters.overdue'), onRemove: () => change({ overdue: undefined }) }] : []),
    ...(search.counterpartyId ? [{ id: 'supplier', label: t('settlement.purchase.filters.supplierChosen'), onRemove: () => change({ counterpartyId: undefined }) }] : []),
    ...(search.from ? [{ id: 'from', label: `${t('settlement.purchase.filters.from')}: ${formatDate(search.from)}`, onRemove: () => change({ from: undefined }) }] : []),
    ...(search.to ? [{ id: 'to', label: `${t('settlement.purchase.filters.to')}: ${formatDate(search.to)}`, onRemove: () => change({ to: undefined }) }] : []),
  ];

  return (
    <>
      <ListPage<PurchaseInvoiceSummary>
        header={{
          title: t('settlement.purchase.title'),
          count: query.isLoading || query.isError ? undefined : formatNumber(total),
          subtitle: t('settlement.purchase.subtitle'),
          actions: canManage ? (
            <Button type='button' onClick={() => setRegistering(true)}>
              <Plus aria-hidden />
              {t('settlement.purchase.register')}
            </Button>
          ) : undefined,
        }}
        filters={{
          search: { value: search.q ?? '', onChange: value => change({ q: value.trim() || undefined }), placeholder: t('settlement.purchase.filters.searchPlaceholder') },
          filters: (
            <>
              <FacetMenu
                label={t('settlement.purchase.filters.payment')}
                icon={CircleDot}
                value={search.paymentStatus ?? ''}
                allLabel={t('settlement.purchase.filters.paymentAll')}
                options={PAYMENT_STATUS_FILTERS.map(s => ({ value: s, label: t(`settlement.paymentStatus.${s}`) }))}
                onValueChange={next => change({ paymentStatus: (next || undefined) as PurchaseSearch['paymentStatus'] })}
              />
              <div className='w-52'>
                <CounterpartyPicker value={search.counterpartyId ?? null} onChange={c => change({ counterpartyId: c?.id })} kind='SUPPLIER' clearable placeholder={t('settlement.purchase.filters.supplier')} aria-label={t('settlement.purchase.filters.supplier')} />
              </div>
              <DatePicker
                mode='single'
                value={search.from ? fromIsoDay(search.from) : undefined}
                onChange={d => change({ from: d ? toIsoDay(d) : undefined })}
                placeholder={t('settlement.purchase.filters.from')}
                disabledDays={search.to ? { after: fromIsoDay(search.to) } : undefined}
                aria-label={t('settlement.purchase.filters.from')}
                className='w-44'
              />
              <DatePicker
                mode='single'
                value={search.to ? fromIsoDay(search.to) : undefined}
                onChange={d => change({ to: d ? toIsoDay(d) : undefined })}
                placeholder={t('settlement.purchase.filters.to')}
                disabledDays={search.from ? { before: fromIsoDay(search.from) } : undefined}
                aria-label={t('settlement.purchase.filters.to')}
                className='w-44'
              />
              <label className='type-body flex items-center gap-2 whitespace-nowrap'>
                <Switch checked={search.overdue === true} onCheckedChange={checked => change({ overdue: checked ? true : undefined })} aria-label={t('settlement.purchase.filters.overdue')} />
                {t('settlement.purchase.filters.overdue')}
              </label>
            </>
          ),
          activeFilters,
          onClearAll: clearAll,
          resultCount: filtered ? total : undefined,
        }}
        table={{
          label: t('settlement.purchase.tableLabel'),
          columns,
          data: rows,
          getRowId: r => r.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: open,
          empty: filtered ? (
            <EmptyState size='inline' icon={FileSearch} title={t('settlement.purchase.filteredEmpty')} actions={<Button variant='outline' onClick={clearAll}>{t('settlement.purchase.clearFilters')}</Button>} />
          ) : (
            <EmptyState
              size='inline'
              icon={FileInput}
              title={t('settlement.purchase.empty.title')}
              description={t('settlement.purchase.empty.description')}
              actions={canManage ? <Button onClick={() => setRegistering(true)}>{t('settlement.purchase.register')}</Button> : undefined}
            />
          ),
        }}
        pagination={total > PURCHASE_PAGE_SIZE ? { page, pageSize: PURCHASE_PAGE_SIZE, total, onPageChange: next => onSearchChange(compact({ ...search, page: next > 1 ? next : undefined })), type: 'simple' } : undefined}
      />
      <PurchaseInvoiceDialog open={registering} onOpenChange={setRegistering} onDone={view => void navigate({ to: FINANCE_PATHS.purchaseInvoice(view.id) })} />
    </>
  );
}
