import { createColumnHelper } from '@tanstack/react-table';
import { Check, Hourglass, ShieldCheck, Undo2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useExecuteRefundMutation, useManualRefundsQuery, type ManualRefund } from '@/api/finance';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { isPlanRestriction } from '@/components/domain/plan/plan-upgrade-store';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { useCan } from '@/lib/access';
import { formatMoney } from '@/lib/format';
import { ListPage } from '@/patterns';

import { financeOperationError } from '../errors';

const column = createColumnHelper<ManualRefund>();

/** SCR-608 Zwroty ręczne (Figma 109:3368): Stripe refunds after disputes / cancellations; DLG-011 confirms. */
export function RefundsScreen() {
  const { t } = useTranslation();
  const query = useManualRefundsQuery();
  const execute = useExecuteRefundMutation();
  const confirm = useUrlDialog('DLG-011');
  const canRefund = useCan('transfer.platform');
  const [selected, setSelected] = React.useState<ManualRefund | null>(null);
  const rows = React.useMemo(() => query.data ?? [], [query.data]);
  const empty = query.isSuccess && rows.length === 0;

  const ask = React.useCallback(
    (row: ManualRefund) => {
      setSelected(row);
      confirm.openDialog();
    },
    [confirm]
  );

  const basisText = React.useCallback(
    (r: ManualRefund) => (r.basisKind === 'CANCELLED_ORDER' ? t('finance.refunds.cancelled', { number: r.basis }) : r.basis),
    [t]
  );

  const columns = React.useMemo<DataTableColumn<ManualRefund>[]>(
    () => [
      column.accessor('number', {
        header: t('finance.refunds.columns.number'),
        cell: (info) => <MonoCell>{info.getValue()}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '150px', mobile: 'title', label: t('finance.refunds.columns.number') },
      }),
      column.accessor('basis', {
        header: t('finance.refunds.columns.basis'),
        cell: (info) => <MonoCell>{basisText(info.row.original)}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', label: t('finance.refunds.columns.basis') },
      }),
      column.accessor('buyerName', {
        header: t('finance.refunds.columns.buyer'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '190px', mobile: 'subtitle', label: t('finance.refunds.columns.buyer') },
      }),
      column.accessor('amount', {
        header: t('finance.refunds.columns.amount'),
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '110px', label: t('finance.refunds.columns.amount') },
      }),
      column.accessor('cardLast4', {
        header: t('finance.refunds.columns.method'),
        cell: (info) => <TextCell>{t('finance.refunds.card', { last4: info.getValue() })}</TextCell>,
        enableSorting: false,
        meta: { width: '140px', label: t('finance.refunds.columns.method') },
      }),
      column.accessor('status', {
        header: t('finance.refunds.columns.status'),
        cell: (info) =>
          info.getValue() === 'TO_DO' ? (
            <StatusChip tone='warning' icon={Hourglass} label={t('finance.refunds.statusLabel.TO_DO')} />
          ) : (
            <StatusChip tone='success' icon={Check} label={t('finance.refunds.statusLabel.REFUNDED')} />
          ),
        enableSorting: false,
        meta: { type: 'status', width: '150px', mobile: 'trailing', label: t('finance.refunds.columns.status') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('finance.common.rowActions')}</span>,
        cell: (info) =>
          canRefund && info.row.original.status === 'TO_DO' ? (
            <ActionsCell actions={[{ label: t('finance.refunds.execute'), icon: Undo2, onSelect: () => ask(info.row.original) }]} />
          ) : null,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('finance.common.rowActions') },
      }),
    ],
    [ask, basisText, canRefund, t]
  );

  const run = async () => {
    if (!selected) return;
    try {
      await execute.mutateAsync(selected.id);
      toast.success(t('finance.refunds.done', { number: selected.number }));
    } catch (error) {
      const err = financeOperationError(t, error, 'finance.refunds');
      if (!isPlanRestriction(error)) toast.error(err?.title ?? t('finance.common.saveErrorTitle'), { description: err?.description });
      throw error;
    }
  };

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      <ListPage
        header={{ title: t('finance.refunds.title'), subtitle: t('finance.refunds.subtitle') }}
        table={{
          label: t('finance.refunds.tableLabel'),
          columns,
          data: rows,
          getRowId: (r) => r.id,
          loading: query.isLoading,
          error: query.isError ? { title: t('finance.common.loadError'), onRetry: () => void query.refetch() } : null,
          onRowClick: (row) => (canRefund && row.status === 'TO_DO' ? ask(row) : undefined),
          empty: <EmptyState size='page' title={t('finance.refunds.empty.title')} />,
        }}
      />
      {empty ? null : <InfoNote icon={ShieldCheck}>{t('finance.refunds.note')}</InfoNote>}
      {selected ? (
        <ConfirmDialog
          open={confirm.open}
          onOpenChange={confirm.onOpenChange}
          type='destructive'
          title={t('finance.refunds.confirm.title', { amount: formatMoney(selected.amount) })}
          description={t('finance.refunds.confirm.description', {
            buyer: selected.buyerName,
            last4: selected.cardLast4,
            basis: basisText(selected),
          })}
          confirmLabel={t('finance.refunds.confirm.submit')}
          cancelLabel={t('finance.refunds.confirm.cancel')}
          onConfirm={run}
        />
      ) : null}
    </div>
  );
}
