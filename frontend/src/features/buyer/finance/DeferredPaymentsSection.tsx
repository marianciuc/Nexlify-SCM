import { CalendarClock, FlaskConical } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAgreementsQuery, useRepayAgreementMutation, useSimulateRepaymentMutation, type AgreementView } from '@/api/billing/financing';
import { ApiError } from '@/api/http';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataTable } from '@/components/data/DataTable';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDate, formatMoney } from '@/lib/format';

import { apiErrorCopy } from '../shared/api-error';

/** Chip tone of an agreement: OVERDUE is the destructive one. */
export const AGREEMENT_TONE = { ACTIVE: 'info', REPAID: 'success', OVERDUE: 'danger' } as const;

/** WS-8 "Płatności odroczone": the buyer's deferred-payment agreements with the (simulated) repayment. */
export function DeferredPaymentsSection() {
  const { t } = useTranslation();
  const agreements = useAgreementsQuery('buyer');
  const repay = useRepayAgreementMutation();
  const simulate = useSimulateRepaymentMutation();
  const [repayingId, setRepayingId] = React.useState<string | null>(null);

  const onRepay = (agreement: AgreementView) => {
    setRepayingId(agreement.id);
    repay.mutate(agreement.id, {
      onSuccess: (started) => {
        // A real provider: its hosted payment page; the agreement is repaid only when the provider confirms.
        if (started.repaymentUrl) window.location.assign(started.repaymentUrl);
        else toast.success(t('buyer.finance.deferred.repayStarted', { order: agreement.orderNumber }));
      },
      onError: (e) => {
        const copy = apiErrorCopy(t, e);
        toast.error(copy.title, { description: copy.description });
      },
      onSettled: () => setRepayingId(null),
    });
  };

  const onSimulate = (agreement: AgreementView) => {
    setRepayingId(agreement.id);
    simulate.mutate(agreement.id, {
      onSuccess: () => toast.success(t('buyer.finance.deferred.repaid', { order: agreement.orderNumber })),
      onError: (e) => {
        const copy = apiErrorCopy(t, e);
        toast.error(copy.title, { description: copy.description });
      },
      onSettled: () => setRepayingId(null),
    });
  };

  const columns = React.useMemo<DataTableColumn<AgreementView>[]>(
    () => [
      { id: 'order', header: t('buyer.finance.deferred.order'), meta: { label: t('buyer.finance.deferred.order'), type: 'mono', mobile: 'title', width: '170px' }, cell: ({ row }) => row.original.orderNumber },
      { id: 'seller', header: t('buyer.finance.deferred.seller'), meta: { label: t('buyer.finance.deferred.seller'), mobile: 'subtitle' }, cell: ({ row }) => <span className='block truncate'>{row.original.seller}</span> },
      { id: 'amount', header: t('buyer.finance.deferred.amount'), meta: { label: t('buyer.finance.deferred.amount'), type: 'number', width: '120px' }, cell: ({ row }) => formatMoney(row.original.amount) },
      { id: 'fee', header: t('buyer.finance.deferred.fee'), meta: { label: t('buyer.finance.deferred.fee'), type: 'number', width: '110px' }, cell: ({ row }) => formatMoney(row.original.feeAmount) },
      { id: 'due', header: t('buyer.finance.deferred.due'), meta: { label: t('buyer.finance.deferred.due'), width: '110px' }, cell: ({ row }) => formatDate(row.original.dueAt) },
      {
        id: 'status',
        header: t('buyer.finance.deferred.status.label'),
        meta: { label: t('buyer.finance.deferred.status.label'), width: '150px', mobile: 'trailing' },
        cell: ({ row }) => (
          <span data-testid={`deferred-status-${row.original.id}`} data-status={row.original.status}>
            <StatusChip tone={AGREEMENT_TONE[row.original.status]} label={t(`buyer.finance.deferred.status.${row.original.status}`)} />
          </span>
        ),
      },
      {
        id: 'actions',
        header: '',
        meta: { width: '120px', mobile: 'hidden' },
        cell: ({ row }) =>
          row.original.status === 'REPAID' ? null : row.original.repaymentSimulation ? (
            <Button
              size='sm'
              variant='default'
              data-testid={`deferred-simulate-${row.original.id}`}
              loading={repayingId === row.original.id}
              disabled={simulate.isPending}
              onClick={() => onSimulate(row.original)}
            >
              {t('buyer.finance.deferred.simulatePay')}
            </Button>
          ) : (
            <Button
              size='sm'
              variant={row.original.status === 'OVERDUE' ? 'default' : 'outline'}
              data-testid={`deferred-repay-${row.original.id}`}
              loading={repayingId === row.original.id}
              disabled={repay.isPending}
              onClick={() => onRepay(row.original)}
            >
              {t('buyer.finance.deferred.repay')}
            </Button>
          ),
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t, repayingId, repay.isPending, simulate.isPending]
  );

  // Financing switched off on this environment (404 FINANCING_DISABLED): no section at all.
  if (agreements.error instanceof ApiError && agreements.error.code === 'FINANCING_DISABLED') return null;

  const overdue = (agreements.data ?? []).filter((a) => a.status === 'OVERDUE');

  return (
    <Section title={t('buyer.finance.deferred.title')} description={t('buyer.finance.deferred.description')} flush>
      <div data-testid='buyer-deferred-list' className='flex flex-col gap-3'>
        {overdue.length > 0 ? (
          <div className='px-4 pt-4'>
            <Notice tone='danger' icon={CalendarClock} title={t('buyer.finance.deferred.overdueTitle', { count: overdue.length })} description={t('buyer.finance.deferred.overdueText')} />
          </div>
        ) : null}
        <div className='px-4'>
          <InfoNote icon={FlaskConical}>{t('buyer.finance.deferred.simulationNote')}</InfoNote>
        </div>
        <DataTable
          variant='plain'
          label={t('buyer.finance.deferred.title')}
          columns={columns}
          data={agreements.data ?? []}
          getRowId={(a) => a.id}
          loading={agreements.isLoading}
          error={agreements.isError ? { onRetry: () => void agreements.refetch() } : null}
          empty={<EmptyState size='inline' title={t('buyer.finance.deferred.empty')} />}
        />
      </div>
    </Section>
  );
}
