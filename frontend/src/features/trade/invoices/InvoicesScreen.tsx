import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CalendarClock, CircleDot, Eye, FileSearch, ShieldCheck, Wallet } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useDirectInvoicesQuery } from '@/api/billing/direct-invoices';
import type { DirectInvoiceKind, DirectInvoiceSummary, InvoicePaymentStatus, KsefStatus } from '@/api/billing/direct-invoices-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, StatusCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import { formatDate, formatMoney, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../../warehouse/shared/columns';
import { WrapCell } from '../trade-cells';
import { TRADE_PATHS } from '../TradeAccess';

import { invoiceTypeLabel } from './invoice-labels';
import { InvoicePaymentCell } from './InvoicePaymentCell';
import { KsefStatusBadge } from './KsefStatusBadge';

export const INVOICES_PAGE_SIZE = 20;

const KINDS: DirectInvoiceKind[] = ['PROFORMA', 'ADVANCE', 'DIRECT', 'DIRECT_CORRECTION'];
const PAYMENT: InvoicePaymentStatus[] = ['UNPAID', 'PARTIALLY_PAID', 'PAID', 'TO_REFUND'];
const KSEF: KsefStatus[] = ['NOT_APPLICABLE', 'PENDING', 'SENT', 'ACCEPTED', 'REJECTED'];

/** SCR-T11 Faktury: the invoices the company issued from its sales orders, filtered by kind and KSeF status, paged. */
/** The net column gives way below 1536 px: nine fixed widths do not fit the card at 1280 and the row actions were clipped. */
const NET_HIDDEN = 'max-[1535px]:hidden';

export function InvoicesScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const [kind, setKind] = React.useState<DirectInvoiceKind | ''>('');
  const [ksefStatus, setKsefStatus] = React.useState<KsefStatus | ''>('');
  const [paymentStatus, setPaymentStatus] = React.useState<InvoicePaymentStatus | ''>('');
  const [overdue, setOverdue] = React.useState(false);
  const [page, setPage] = React.useState(1);
  const query = useDirectInvoicesQuery({ kind, ksefStatus, paymentStatus, overdue, page: page - 1, size: INVOICES_PAGE_SIZE });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const col = React.useMemo(() => createColumnHelper<DirectInvoiceSummary>(), []);
  const open = (row: DirectInvoiceSummary) => void navigate({ to: TRADE_PATHS.invoice(row.id) });

  const columns: DataTableColumn<DirectInvoiceSummary>[] = staticColumns([
    col.accessor(r => r.kind, {
      id: 'kind',
      header: t('trade.invoices.list.columns.kind'),
      meta: { label: t('trade.invoices.list.columns.kind'), width: '120px' },
      cell: ({ row }) => (
        <WrapCell secondary={row.original.status === 'CANCELLED' ? t('trade.invoices.status.CANCELLED') : undefined}>
          {invoiceTypeLabel(t, row.original.kind, row.original.faKind)}
        </WrapCell>
      ),
    }),
    col.accessor(r => r.number, {
      id: 'number',
      header: t('trade.invoices.list.columns.number'),
      meta: { type: 'mono', label: t('trade.invoices.list.columns.number'), width: '160px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor(r => r.buyerName, {
      id: 'buyerName',
      header: t('trade.invoices.list.columns.counterparty'),
      meta: { label: t('trade.invoices.list.columns.counterparty'), mobile: 'subtitle' },
      cell: info => <WrapCell>{info.getValue()}</WrapCell>,
    }),
    col.accessor(r => r.issuedAt, {
      id: 'issuedAt',
      header: t('trade.invoices.list.columns.date'),
      meta: { label: t('trade.invoices.list.columns.date'), width: '100px' },
      cell: info => formatDate(info.getValue()),
    }),
    col.accessor(r => r.net, {
      id: 'net',
      header: t('trade.invoices.list.columns.net'),
      meta: { type: 'number', label: t('trade.invoices.list.columns.net'), width: '110px', headerClassName: NET_HIDDEN, cellClassName: NET_HIDDEN },
      cell: info => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
    }),
    col.accessor(r => r.gross, {
      id: 'gross',
      header: t('trade.invoices.list.columns.gross'),
      meta: { type: 'number', label: t('trade.invoices.list.columns.gross'), width: '110px', mobile: 'trailing' },
      cell: info => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
    }),
    col.accessor(r => r.paymentStatus, {
      id: 'paymentStatus',
      header: t('trade.invoices.list.columns.payment'),
      meta: { type: 'status', label: t('trade.invoices.list.columns.payment'), width: '165px' },
      cell: ({ row }) => (
        <StatusCell>
          <InvoicePaymentCell invoice={row.original} />
        </StatusCell>
      ),
    }),
    col.accessor(r => r.ksefStatus, {
      id: 'ksefStatus',
      header: t('trade.invoices.list.columns.ksef'),
      meta: { type: 'status', label: t('trade.invoices.list.columns.ksef'), width: '150px' },
      cell: ({ row }) => (
        <StatusCell>
          <KsefStatusBadge status={row.original.ksefStatus} errorCode={row.original.ksefErrorCode} errorText={row.original.ksefErrorText} />
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '48px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell actions={[{ label: t('trade.invoices.list.open'), icon: Eye, onSelect: () => open(row.original) }]} />
      ),
    }),
  ]);

  const activeFilters: ActiveFilter[] = [
    ...(kind
      ? [{ id: 'kind', label: `${t('trade.invoices.list.filters.kind')}: ${t(`trade.invoices.kind.${kind}`)}`, onRemove: () => { setKind(''); setPage(1); } }]
      : []),
    ...(ksefStatus
      ? [{ id: 'ksef', label: `${t('trade.invoices.list.filters.ksef')}: ${t(`trade.invoices.ksef.${ksefStatus}`)}`, onRemove: () => { setKsefStatus(''); setPage(1); } }]
      : []),
    ...(paymentStatus
      ? [{ id: 'payment', label: `${t('trade.invoices.list.filters.payment')}: ${t(`trade.invoices.list.paymentStatus.${paymentStatus}`)}`, onRemove: () => { setPaymentStatus(''); setPage(1); } }]
      : []),
    ...(overdue
      ? [{ id: 'overdue', label: `${t('trade.invoices.list.filters.due')}: ${t('trade.invoices.list.filters.overdue')}`, onRemove: () => { setOverdue(false); setPage(1); } }]
      : []),
  ];
  const hasFilters = activeFilters.length > 0;
  const clearAll = () => {
    setKind('');
    setKsefStatus('');
    setPaymentStatus('');
    setOverdue(false);
    setPage(1);
  };

  return (
    <ListPage<DirectInvoiceSummary>
      header={{
        title: t('trade.invoices.list.title'),
        count: query.isLoading || query.isError ? undefined : formatNumber(total),
        subtitle: t('trade.invoices.list.subtitle'),
      }}
      filters={{
        filters: (
          <>
            <FacetMenu
              label={t('trade.invoices.list.filters.kind')}
              icon={CircleDot}
              value={kind}
              allLabel={t('trade.invoices.list.filters.kindAll')}
              options={KINDS.map(k => ({ value: k, label: t(`trade.invoices.kind.${k}`) }))}
              onValueChange={next => {
                setKind(next as DirectInvoiceKind | '');
                setPage(1);
              }}
            />
            <FacetMenu
              label={t('trade.invoices.list.filters.ksef')}
              icon={ShieldCheck}
              value={ksefStatus}
              allLabel={t('trade.invoices.list.filters.ksefAll')}
              options={KSEF.map(k => ({ value: k, label: t(`trade.invoices.ksef.${k}`) }))}
              onValueChange={next => {
                setKsefStatus(next as KsefStatus | '');
                setPage(1);
              }}
            />
            <FacetMenu
              label={t('trade.invoices.list.filters.payment')}
              icon={Wallet}
              value={paymentStatus}
              allLabel={t('trade.invoices.list.filters.paymentAll')}
              options={PAYMENT.map(p => ({ value: p, label: t(`trade.invoices.list.paymentStatus.${p}`) }))}
              onValueChange={next => {
                setPaymentStatus(next as InvoicePaymentStatus | '');
                setPage(1);
              }}
            />
            <FacetMenu
              label={t('trade.invoices.list.filters.due')}
              icon={CalendarClock}
              value={overdue ? 'overdue' : ''}
              allLabel={t('trade.invoices.list.filters.dueAll')}
              options={[{ value: 'overdue', label: t('trade.invoices.list.filters.overdue') }]}
              onValueChange={next => {
                setOverdue(next === 'overdue');
                setPage(1);
              }}
            />
          </>
        ),
        activeFilters,
        onClearAll: clearAll,
        resultCount: hasFilters ? total : undefined,
      }}
      table={{
        label: t('trade.invoices.list.tableLabel'),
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
            title={t('trade.invoices.list.filteredEmpty')}
            actions={
              <Button variant='outline' onClick={clearAll}>
                {t('trade.invoices.list.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState
            size='inline'
            icon={FileSearch}
            title={t('trade.invoices.list.empty.title')}
            description={t('trade.invoices.list.empty.description')}
          />
        ),
      }}
      pagination={
        total > INVOICES_PAGE_SIZE ? { page, pageSize: INVOICES_PAGE_SIZE, total, onPageChange: setPage, type: 'simple' } : undefined
      }
    />
  );
}
