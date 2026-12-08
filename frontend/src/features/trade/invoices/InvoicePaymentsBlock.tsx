import { Link } from '@tanstack/react-router';
import { Banknote, Landmark, Undo2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import type { DirectInvoiceView } from '@/api/billing/direct-invoices-types';
import { fromGrosze } from '@/api/billing/invoice-money';
import { useInvoiceAllocations, useReleaseAllocation } from '@/api/billing/settlements';
import type { AllocationView, PurchasePaymentStatus } from '@/api/billing/settlements-types';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList, type KeyValueItem } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { useCan } from '@/lib/access';
import { formatDate, formatDateTime, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';

import { FINANCE_PATHS } from '../../settlements/finance-paths';
import { PaymentDialog } from '../../settlements/payments/PaymentDialog';
import { PaymentStatusChip } from '../../settlements/purchase/PaymentStatusChip';
import { ReasonDialog } from '../../settlements/ReasonDialog';

import { isSettlementItem, openGrosze, useOverdueText } from './InvoicePaymentCell';

const DASH = '—';

type Dialog = null | 'register' | 'cash' | 'refund';

/**
 * "Płatności" of an invoice card (SCR-T12): to pay, paid, remaining, status, due date with days overdue, the allocations
 * behind the paid amount (released by `finance.operate` while the server allows it) and the buttons that register a payment
 * for what is open, take cash (KP) or refund an overpayment. Not rendered without `finance.read`, for a pro forma, a
 * correction or a cancelled invoice.
 */
export function InvoicePaymentsBlock({ invoice }: { invoice: DirectInvoiceView }) {
  const canRead = useCan('finance.read');
  const applies = invoice.kind !== 'PROFORMA' && invoice.kind !== 'DIRECT_CORRECTION' && invoice.status !== 'CANCELLED' && isSettlementItem(invoice);
  return canRead && applies ? <PaymentsSection invoice={invoice} /> : null;
}

function PaymentsSection({ invoice }: { invoice: DirectInvoiceView }) {
  const { t } = useTranslation();
  const canOperate = useCan('finance.operate');
  const overdueText = useOverdueText();
  const allocations = useInvoiceAllocations(invoice.id);
  const release = useReleaseAllocation();
  const [dialog, setDialog] = React.useState<Dialog>(null);
  const [releasing, setReleasing] = React.useState<AllocationView | null>(null);

  const open = openGrosze(invoice);
  const refund = invoice.paymentStatus === 'TO_REFUND' && open < 0n;
  const owed = open > 0n;
  const overdue = overdueText(invoice.daysOverdue);
  // the amount is in the invoice's own grosze: the allocation row of the dialog must equal it exactly
  const amount = fromGrosze(open < 0n ? -open : open);
  const target = [{ targetType: 'SALES_INVOICE' as const, targetId: invoice.id, amount, label: invoice.number }];
  const counterpartyId = invoice.counterpartyId ?? undefined;
  const canAct = canOperate && counterpartyId !== undefined;

  const items: KeyValueItem[] = [
    { id: 'payable', label: t('settlement.invoicePayments.payable'), value: formatMoney(invoice.payable) },
    { id: 'settled', label: t('settlement.invoicePayments.settled'), value: formatMoney(invoice.settled) },
    refund
      ? { id: 'open', label: t('settlement.invoicePayments.refund'), value: formatMoney(amount), total: true }
      : { id: 'open', label: t('settlement.invoicePayments.open'), value: formatMoney(invoice.open), total: true },
    { id: 'status', label: t('settlement.invoicePayments.status'), value: <PaymentStatusChip status={invoice.paymentStatus as PurchasePaymentStatus} overdue={overdue !== null} /> },
    ...(invoice.dueDate
      ? [
          {
            id: 'due',
            label: t('settlement.invoicePayments.due'),
            value: (
              <span data-testid='payments-due'>
                {formatDate(invoice.dueDate)}
                {overdue ? <span className='type-caption ml-2 text-status-danger-fg'>{overdue}</span> : null}
              </span>
            ),
          },
        ]
      : []),
  ];

  const actions = canAct ? (
    <>
      {owed ? (
        <>
          <Button type='button' size='sm' variant='outline' onClick={() => setDialog('register')}>
            <Landmark aria-hidden />
            {t('settlement.invoicePayments.register')}
          </Button>
          <Button type='button' size='sm' onClick={() => setDialog('cash')}>
            <Banknote aria-hidden />
            {t('settlement.invoicePayments.cash')}
          </Button>
        </>
      ) : null}
      {refund ? (
        <Button type='button' size='sm' onClick={() => setDialog('refund')}>
          <Undo2 aria-hidden />
          {t('settlement.invoicePayments.refundAction')}
        </Button>
      ) : null}
    </>
  ) : undefined;

  const rows = allocations.data ?? [];
  return (
    <>
      <Section title={t('settlement.invoicePayments.title')} actions={actions} data-testid='invoice-payments'>
        <div className='flex flex-col gap-4'>
          <KeyValueList items={items} />
          {allocations.isError ? (
            <Notice
              tone='danger'
              layout='inline'
              title={t('settlement.invoicePayments.loadError')}
              action={
                <Button type='button' size='sm' variant='outline' onClick={() => void allocations.refetch()}>
                  {t('settlement.payment.retry')}
                </Button>
              }
            />
          ) : rows.length > 0 ? (
            <div className='overflow-hidden rounded-md border border-border'>
              <Table aria-label={t('settlement.invoicePayments.allocationsLabel')}>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t('settlement.invoicePayments.columns.payment')}</TableHead>
                    <TableHead className='text-right'>{t('settlement.invoicePayments.columns.amount')}</TableHead>
                    <TableHead>{t('settlement.invoicePayments.columns.status')}</TableHead>
                    <TableHead className='w-28' />
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {rows.map(a => {
                    const released = a.status === 'RELEASED';
                    return (
                      <React.Fragment key={a.id}>
                        <TableRow data-testid={`invoice-allocation-${a.id}`} className={cn(released && 'text-muted-foreground', released && '[&>td]:border-b-0')}>
                          <TableCell className='whitespace-normal'>
                            <Link to={FINANCE_PATHS.payment(a.paymentId)} className='type-mono text-primary hover:underline'>
                              {a.paymentNumber}
                            </Link>
                            <span className='type-caption block text-muted-foreground'>
                              {formatDate(a.paymentDate)} · {t(`settlement.allocationOrigin.${a.origin}`)}
                            </span>
                          </TableCell>
                          <TableCell className={cn('text-right tabular-nums', released && 'line-through')}>{formatMoney(a.amount)}</TableCell>
                          <TableCell className='whitespace-normal'>
                            <StatusChip tone={released ? 'muted' : 'success'} label={t(`settlement.allocationStatus.${a.status}`)} />
                          </TableCell>
                          <TableCell className='text-right'>
                            {canOperate && !released && a.actions.canRelease ? (
                              <Button
                                type='button'
                                variant='outline'
                                size='sm'
                                onClick={() => setReleasing(a)}
                                aria-label={t('settlement.invoicePayments.releaseFor', { number: a.paymentNumber })}
                              >
                                {t('settlement.invoicePayments.release')}
                              </Button>
                            ) : null}
                          </TableCell>
                        </TableRow>
                        {released ? (
                          <TableRow className='text-muted-foreground'>
                            <TableCell colSpan={4} className='type-caption whitespace-normal pt-0'>
                              {t('settlement.invoicePayments.releasedInfo', {
                                at: a.releasedAt ? formatDateTime(a.releasedAt) : DASH,
                                who: a.releasedByEmail ?? DASH,
                                reason: a.releaseReason ?? DASH,
                              })}
                            </TableCell>
                          </TableRow>
                        ) : null}
                      </React.Fragment>
                    );
                  })}
                </TableBody>
              </Table>
            </div>
          ) : allocations.isSuccess ? (
            <p className='type-body text-muted-foreground'>{t('settlement.invoicePayments.none')}</p>
          ) : null}
        </div>
      </Section>

      <PaymentDialog
        open={dialog !== null}
        onOpenChange={next => !next && setDialog(null)}
        direction={dialog === 'refund' ? 'OUT' : 'IN'}
        preset={{
          method: dialog === 'cash' ? 'CASH' : 'BANK_TRANSFER',
          counterpartyId,
          purpose: 'COUNTERPARTY',
          amount,
          allocations: target,
        }}
      />
      <ReasonDialog
        open={releasing !== null}
        onOpenChange={next => !next && setReleasing(null)}
        title={t('settlement.invoicePayments.releaseTitle', { number: releasing?.paymentNumber ?? '', invoice: invoice.number })}
        description={t('settlement.invoicePayments.releaseText', { amount: formatMoney(releasing?.amount ?? '0.00') })}
        confirmLabel={t('settlement.invoicePayments.release')}
        onConfirm={(reason, idempotencyKey) =>
          release.mutateAsync({ id: releasing!.id, input: { reason }, idempotencyKey }).then(() => {
            toast.success(t('settlement.invoicePayments.released', { number: releasing!.paymentNumber }));
          })
        }
      />
    </>
  );
}
