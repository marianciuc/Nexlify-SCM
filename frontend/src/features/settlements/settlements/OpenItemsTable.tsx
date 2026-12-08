import { Link } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import type { TFunction } from 'i18next';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { OpenItemView } from '@/api/billing/settlements-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { NumberCell } from '@/components/data/DataTableCells';
import { StatusChip } from '@/components/status/StatusChip';
import { invoiceTypeLabel } from '@/features/trade/invoices/invoice-labels';
import { TRADE_PATHS } from '@/features/trade/TradeAccess';
import { formatDate, formatMoney } from '@/lib/format';

import { WrapCell } from '../../trade/trade-cells';
import { staticColumns } from '../../warehouse/shared/columns';
import { FINANCE_PATHS } from '../finance-paths';

/** Where an open item lives: a sales invoice in the trade card, a supplier invoice in its own card. */
export const itemPath = (item: Pick<OpenItemView, 'targetType' | 'id'>): string =>
  item.targetType === 'PURCHASE_INVOICE' ? FINANCE_PATHS.purchaseInvoice(item.id) : TRADE_PATHS.invoice(item.id);

/** "Faktura zaliczkowa", "Faktura zakupu": what the item is, from the kind the server sent. */
export function itemKindLabel(t: TFunction, item: Pick<OpenItemView, 'targetType' | 'kind' | 'faKind'>): string {
  return item.targetType === 'PURCHASE_INVOICE' ? t('settlement.targetKind.PURCHASE_INVOICE') : invoiceTypeLabel(t, item.kind, item.faKind);
}

export interface OpenItemsTableProps {
  rows: OpenItemView[];
  /** Accessible name of the table. */
  label: string;
  /** The counterparty column (the list of all counterparties) or not (a counterparty's own card). */
  showCounterparty?: boolean;
  loading?: boolean;
  error?: { onRetry: () => void } | null;
  empty?: React.ReactNode;
  footer?: React.ReactNode;
  variant?: 'card' | 'plain';
}

/** An overdue sales invoice (not an advance) without an interest estimate: the rate table has no rate for it (spec 5.11.4). */
function lacksRate(row: OpenItemView): boolean {
  return row.side === 'RECEIVABLE' && row.faKind !== 'ZAL' && (row.daysOverdue ?? 0) > 0 && row.interestEstimate === null;
}

/**
 * Open items of one side or both: document, due date, amount to pay and left, days overdue with the aging bucket and, only when
 * at least one row carries an estimate, the interest column (an estimate from today's overdue amount, not a booked amount).
 */
export function OpenItemsTable({ rows, label, showCounterparty = false, loading, error, empty, footer, variant = 'card' }: OpenItemsTableProps) {
  const { t } = useTranslation();
  const col = React.useMemo(() => createColumnHelper<OpenItemView>(), []);
  const showInterest = rows.some(r => r.interestEstimate !== null || lacksRate(r));
  const columns: DataTableColumn<OpenItemView>[] = staticColumns([
    col.accessor(r => r.number, {
      id: 'number',
      header: t('settlement.openItems.columns.document'),
      meta: { type: 'mono', label: t('settlement.openItems.columns.document'), width: '190px', mobile: 'title' },
      cell: ({ row }) => (
        <span className='flex min-w-0 flex-col items-start gap-0.5'>
          <Link to={itemPath(row.original)} className='type-mono text-primary hover:underline' onClick={event => event.stopPropagation()}>
            {row.original.number}
          </Link>
          <span className='type-caption text-muted-foreground'>{itemKindLabel(t, row.original)}</span>
        </span>
      ),
    }),
    ...(showCounterparty
      ? [
          col.accessor(r => r.counterpartyName, {
            id: 'counterparty',
            header: t('settlement.openItems.columns.counterparty'),
            meta: { label: t('settlement.openItems.columns.counterparty'), mobile: 'subtitle' },
            cell: ({ row }) => (
              <WrapCell>
                <Link to={FINANCE_PATHS.counterparty(row.original.counterpartyId)} className='text-primary hover:underline'>
                  {row.original.counterpartyName}
                </Link>
              </WrapCell>
            ),
          }),
        ]
      : []),
    col.accessor(r => r.dueDate ?? '', {
      id: 'due',
      header: t('settlement.openItems.columns.due'),
      meta: { label: t('settlement.openItems.columns.due'), width: '120px' },
      cell: ({ row }) => (
        <span className='flex flex-col'>
          {row.original.dueDate ? formatDate(row.original.dueDate) : '—'}
          <span className='type-caption text-muted-foreground'>{t('settlement.openItems.issued', { date: formatDate(row.original.issueDate) })}</span>
        </span>
      ),
    }),
    col.accessor(r => r.payable, {
      id: 'payable',
      header: t('settlement.openItems.columns.payable'),
      meta: { type: 'number', label: t('settlement.openItems.columns.payable'), width: '120px' },
      cell: ({ row }) => <NumberCell>{formatMoney(row.original.payable)}</NumberCell>,
    }),
    col.accessor(r => r.open, {
      id: 'open',
      header: t('settlement.openItems.columns.open'),
      meta: { type: 'number', label: t('settlement.openItems.columns.open'), width: '120px', mobile: 'trailing' },
      cell: ({ row }) => <NumberCell>{formatMoney(row.original.open)}</NumberCell>,
    }),
    col.accessor(r => r.daysOverdue ?? -1, {
      id: 'delay',
      header: t('settlement.openItems.columns.delay'),
      meta: { label: t('settlement.openItems.columns.delay'), width: '130px' },
      cell: ({ row }) => {
        const { daysOverdue, bucket } = row.original;
        if (daysOverdue === null) return <span className='text-muted-foreground'>—</span>;
        if (daysOverdue <= 0) return <span className='text-muted-foreground'>{t('settlement.openItems.notDue')}</span>;
        return (
          <span className='flex flex-col items-start gap-1'>
            {t('settlement.days', { count: daysOverdue })}
            {bucket ? <StatusChip tone={bucket === 'D1_30' ? 'warning' : 'danger'} label={t(`settlement.bucket.${bucket}`)} /> : null}
          </span>
        );
      },
    }),
    ...(showInterest
      ? [
          col.accessor(r => r.interestEstimate ?? '', {
            id: 'interest',
            header: `${t('settlement.openItems.columns.interest')}*`,
            meta: { type: 'number', label: t('settlement.openItems.columns.interest'), width: '110px' },
            cell: ({ row }) =>
              row.original.interestEstimate !== null ? <NumberCell>{formatMoney(row.original.interestEstimate)}</NumberCell> : <NumberCell className='text-muted-foreground'>{lacksRate(row.original) ? t('settlement.openItems.noRate') : '—'}</NumberCell>,
          }),
        ]
      : []),
  ]);

  return (
    <DataTable<OpenItemView>
      label={label}
      columns={columns}
      data={rows}
      getRowId={r => `${r.targetType}:${r.id}`}
      loading={loading}
      error={error}
      empty={empty}
      footer={
        showInterest || footer ? (
          <>
            {showInterest ? <p className='type-caption px-4 py-2 text-muted-foreground'>* {t('settlement.interestNote')}</p> : null}
            {footer}
          </>
        ) : undefined
      }
      variant={variant}
    />
  );
}
