import { zodResolver } from '@hookform/resolvers/zod';
import { createColumnHelper } from '@tanstack/react-table';
import { Banknote, BadgeCheck, Check, CircleX, ExternalLink, Link2 } from 'lucide-react';
import * as React from 'react';
import { useForm, useWatch } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import {
  OPEN_INVOICES,
  useAssignTransferMutation,
  useBankTransferStatsQuery,
  useBankTransfersQuery,
  type BankTransfer,
  type BankTransferStatus,
} from '@/api/finance';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { FormFieldSelect } from '@/components/forms/common';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Form } from '@/components/ui/form';
import { Notice } from '@/features/buyer/shared/Notice';
import { useCan } from '@/lib/access';
import { EMPTY_VALUE, formatDate, formatDateTime, formatIban, formatMoney, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns';

import { financeOperationError } from '../errors';

const STATUS_META: Record<BankTransferStatus, { tone: 'warning' | 'danger' | 'success'; icon: typeof Check }> = {
  TO_ASSIGN: { tone: 'warning', icon: ExternalLink },
  NO_MATCH: { tone: 'danger', icon: CircleX },
  ASSIGNED: { tone: 'success', icon: Check },
};

const toGrosze = (amount: string) => Math.round(Number(amount) * 100);

const column = createColumnHelper<BankTransfer>();

/** SCR-604 Płatności przelewem (Figma 109:2617): MT940 inflows matched to invoices; E "Wszystko rozliczone". */
export function TransfersScreen() {
  const { t } = useTranslation();
  const query = useBankTransfersQuery();
  const stats = useBankTransferStatsQuery();
  const dialog = useUrlDialog('DLG-214');
  const canAssign = useCan('transfer.platform');
  const [selected, setSelected] = React.useState<BankTransfer | null>(null);

  const rows = React.useMemo(() => query.data ?? [], [query.data]);
  const open = rows.filter((r) => r.status !== 'ASSIGNED');
  const openAmount = open.reduce((sum, r) => sum + toGrosze(r.amount), 0) / 100;
  const empty = query.isSuccess && open.length === 0;

  const assign = React.useCallback(
    (row: BankTransfer) => {
      setSelected(row);
      dialog.openDialog();
    },
    [dialog]
  );

  const columns = React.useMemo<DataTableColumn<BankTransfer>[]>(
    () => [
      column.accessor('bookedAt', {
        header: t('finance.transfers.columns.date'),
        cell: (info) => <TextCell>{formatDate(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '110px', mobile: 'subtitle', label: t('finance.transfers.columns.date') },
      }),
      column.accessor('senderAccount', {
        header: t('finance.transfers.columns.account'),
        cell: (info) => <MonoCell>{formatIban(info.getValue())}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', label: t('finance.transfers.columns.account') },
      }),
      column.accessor('senderName', {
        header: t('finance.transfers.columns.sender'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { width: '200px', mobile: 'title', label: t('finance.transfers.columns.sender') },
      }),
      column.accessor('amount', {
        header: t('finance.transfers.columns.amount'),
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '120px', label: t('finance.transfers.columns.amount') },
      }),
      column.accessor('suggestedInvoice', {
        header: t('finance.transfers.columns.invoice'),
        cell: (info) => <MonoCell>{info.getValue() ?? EMPTY_VALUE}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '170px', label: t('finance.transfers.columns.invoice') },
      }),
      column.accessor('status', {
        header: t('finance.transfers.columns.status'),
        cell: (info) => {
          const status: BankTransferStatus = info.getValue();
          const meta = STATUS_META[status];
          return <StatusChip tone={meta.tone} icon={meta.icon} label={t(`finance.transfers.statusLabel.${status}`)} />;
        },
        enableSorting: false,
        meta: { type: 'status', width: '170px', mobile: 'trailing', label: t('finance.transfers.columns.status') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('finance.common.rowActions')}</span>,
        cell: (info) =>
          canAssign && info.row.original.status !== 'ASSIGNED' ? (
            <ActionsCell actions={[{ label: t('finance.transfers.assign'), icon: Link2, onSelect: () => assign(info.row.original) }]} />
          ) : null,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('finance.common.rowActions') },
      }),
    ],
    [assign, canAssign, t]
  );

  const s = stats.data;
  return (
    <>
      <ListPage
        header={{
          title: t('finance.transfers.title'),
          subtitle: s ? t('finance.transfers.subtitle', { date: formatDateTime(s.lastImportAt) }) : t('finance.transfers.subtitleNoImport'),
        }}
        above={
          empty ? null : (
            <KpiGrid columns={3} label={t('finance.transfers.kpi.label')}>
              <KpiCard
                label={t('finance.transfers.kpi.unassigned')}
                icon={ExternalLink}
                loading={query.isLoading || stats.isLoading}
                value={query.data ? formatNumber(open.length) : null}
                delta={s ? { value: formatNumber(s.unassignedDelta), direction: 'down', positive: true } : undefined}
                comparison={formatMoney(openAmount.toFixed(2))}
              />
              <KpiCard
                label={t('finance.transfers.kpi.assigned')}
                icon={BadgeCheck}
                loading={stats.isLoading}
                error={stats.isError}
                onRetry={() => void stats.refetch()}
                value={s ? formatNumber(s.assigned7d) : null}
                comparison={s ? formatMoney(s.assigned7dAmount) : null}
              />
              <KpiCard
                label={t('finance.transfers.kpi.overpayments')}
                icon={Banknote}
                loading={stats.isLoading}
                error={stats.isError}
                onRetry={() => void stats.refetch()}
                value={s ? formatNumber(s.overpayments) : null}
                comparison={s ? formatMoney(s.overpaymentsAmount) : null}
              />
            </KpiGrid>
          )
        }
        table={{
          label: t('finance.transfers.tableLabel'),
          columns,
          data: empty ? [] : rows,
          getRowId: (r) => r.id,
          loading: query.isLoading,
          error: query.isError ? { title: t('finance.common.loadError'), onRetry: () => void query.refetch() } : null,
          onRowClick: (row) => (canAssign && row.status !== 'ASSIGNED' ? assign(row) : undefined),
          empty: <EmptyState size='page' title={t('finance.transfers.empty.title')} />,
        }}
      />
      {selected ? <AssignTransferDialog transfer={selected} open={dialog.open} onOpenChange={dialog.onOpenChange} /> : null}
    </>
  );
}

/**
 * Przypisz do faktury (84 SCR-604.01 → DLG-214 "via Prototype"): the platform variant of DLG-214 — the
 * operator picks the invoice the inflow pays; a different amount is booked as over/underpayment.
 */
function AssignTransferDialog({ transfer, open, onOpenChange }: { transfer: BankTransfer; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const mutation = useAssignTransferMutation();
  const schema = React.useMemo(() => z.object({ invoice: z.string().min(1, t('finance.transfers.assignDialog.invoiceRequired')) }), [t]);
  type Values = z.infer<typeof schema>;
  const defaults = React.useCallback((): Values => ({ invoice: transfer.suggestedInvoice ?? '' }), [transfer]);
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults() });
  const invoiceNumber = useWatch({ control: form.control, name: 'invoice' });
  const invoice = OPEN_INVOICES.find((i) => i.number === invoiceNumber);

  React.useEffect(() => {
    if (open) {
      form.reset(defaults());
      mutation.reset();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, transfer.id]);

  const submit = form.handleSubmit(async ({ invoice: number }) => {
    try {
      await mutation.mutateAsync({ transferId: transfer.id, invoiceNumber: number });
      toast.success(t('finance.transfers.assignDialog.done', { invoice: number }));
      onOpenChange(false);
    } catch {
      // shown in the dialog Alert
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('finance.transfers.assignDialog.title')}
      description={t('finance.transfers.assignDialog.description', {
        sender: transfer.senderName,
        amount: formatMoney(transfer.amount),
        date: formatDate(transfer.bookedAt),
      })}
      submitLabel={
        <>
          <Link2 aria-hidden />
          {t('finance.transfers.assignDialog.submit')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={financeOperationError(t, mutation.error, 'finance.transfers')}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='invoice'
          label={t('finance.transfers.assignDialog.invoice')}
          placeholder={t('finance.transfers.assignDialog.invoicePlaceholder')}
          required
          options={OPEN_INVOICES.map((i) => ({
            value: i.number,
            label: t('finance.transfers.assignDialog.invoiceOption', { number: i.number, buyer: i.buyer, amount: formatMoney(i.gross) }),
          }))}
        />
        {invoice && toGrosze(invoice.gross) !== toGrosze(transfer.amount) ? (
          <Notice tone='warning' title={t('finance.transfers.assignDialog.mismatch')} description={t('finance.transfers.assignDialog.mismatchDescription')} />
        ) : null}
      </Form>
    </FormDialog>
  );
}
