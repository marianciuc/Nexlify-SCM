import { Link } from '@tanstack/react-router';
import type { TFunction } from 'i18next';
import { Ban, FileText, Plus, Undo2 } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { toGrosze } from '@/api/billing/invoice-money';
import { downloadSettlementFile, useCancelPayment, useFinanceAudit, usePayment, useReleaseAllocation } from '@/api/billing/settlements';
import type { AllocationTargetType, AllocationView, AuditEntryView, PaymentView } from '@/api/billing/settlements-types';
import { isApiError } from '@/api/http';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList, type KeyValueItem } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { useCrumbLabel } from '@/components/navigation/crumb-label';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { invoiceTypeLabel } from '@/features/trade/invoices/invoice-labels';
import { TRADE_PATHS } from '@/features/trade/TradeAccess';
import { useCan } from '@/lib/access';
import { formatDate, formatDateTime, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns/DetailPage';

import { FINANCE_PATHS } from '../finance-paths';
import { ReasonDialog } from '../ReasonDialog';
import { useSettlementError } from '../settlement-errors';

import { AllocateDialog } from './AllocateDialog';
import { PaymentDialog } from './PaymentDialog';
import { StornoDialog } from './StornoDialog';

const DASH = '—';

/** Where a document the payment was allocated to lives: its own card. */
export function targetPath(type: AllocationTargetType, id: string): string {
  switch (type) {
    case 'SALES_INVOICE':
      return TRADE_PATHS.invoice(id);
    case 'PURCHASE_INVOICE':
      return FINANCE_PATHS.purchaseInvoice(id);
    default:
      return FINANCE_PATHS.payment(id);
  }
}

/** "Faktura zaliczkowa", "Faktura zakupu", "Płatność": what the allocated document is, from the kind the server sent. */
function targetLabel(t: TFunction, a: AllocationView): string {
  if (a.targetType === 'SALES_INVOICE' && a.targetKind) return invoiceTypeLabel(t, a.targetKind, a.targetFaKind);
  if (a.targetType === 'PURCHASE_INVOICE') return t(a.targetKind === 'CORRECTION' ? 'settlement.targetKind.PURCHASE_CORRECTION' : 'settlement.targetKind.PURCHASE_INVOICE');
  return t(`settlement.targetType.${a.targetType}`);
}

/** SCR-F04 Płatność — karta: data, PDF (cash), allocations with release, "Rozlicz", "Anuluj" / "Storno" (as the server allows), history for the audit role. */
export function PaymentScreen({ paymentId }: { paymentId: string }) {
  const { t } = useTranslation();
  const query = usePayment(paymentId);
  const back = (
    <BackLink to={FINANCE_PATHS.payments} variant='link'>
      {t('settlement.paymentCard.back')}
    </BackLink>
  );
  if (!query.data) {
    const missing = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('settlement.paymentCard.title') }}
        state={query.isLoading ? { type: 'loading' } : query.isError && !missing ? { type: 'error', onRetry: () => void query.refetch() } : { type: 'notFound' }}
      >
        {null}
      </DetailPage>
    );
  }
  return <PaymentCard key={paymentId} payment={query.data} back={back} />;
}

function PaymentCard({ payment, back }: { payment: PaymentView; back: React.ReactNode }) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const canOperate = useCan('finance.operate');
  const canManage = useCan('finance.manage');
  const canAudit = useCan('finance.audit');
  // the settlement card of the counterparty (F06) for those who may read it, else the trade card
  const canRead = useCan('finance.read');
  const cancel = useCancelPayment();
  const release = useReleaseAllocation();
  const [dialog, setDialog] = React.useState<'allocate' | 'refund' | 'cancel' | 'storno' | null>(null);
  const [releasing, setReleasing] = React.useState<AllocationView | null>(null);
  const [fileError, setFileError] = React.useState<unknown>(null);
  const { actions } = payment;
  const cancelled = payment.status === 'CANCELLED';
  useCrumbLabel(payment.number);

  // an overpayment (or a released payment) is given back by the opposite payment allocated to this one (§5.7.3, target PAYMENT)
  const canRefundOverpayment =
    canOperate && actions.canAllocate && !cancelled && payment.purpose === 'COUNTERPARTY' && payment.counterparty !== null && (toGrosze(payment.unallocated) ?? 0n) > 0n;

  const pdf = async () => {
    setFileError(null);
    try {
      await downloadSettlementFile('payment-pdf', { id: payment.id });
    } catch (error) {
      setFileError(error);
    }
  };

  const headerActions = (
    <>
      {canOperate && actions.canAllocate ? (
        <Button type='button' onClick={() => setDialog('allocate')}>
          <Plus aria-hidden />
          {t('settlement.paymentCard.allocate')}
        </Button>
      ) : null}
      {canRefundOverpayment ? (
        <Button type='button' variant='outline' onClick={() => setDialog('refund')}>
          <Undo2 aria-hidden />
          {t('settlement.paymentCard.refundOverpayment')}
        </Button>
      ) : null}
      {actions.canPrint && payment.method === 'CASH' ? (
        <Button type='button' variant='outline' onClick={() => void pdf()}>
          <FileText aria-hidden />
          {t('settlement.paymentCard.pdf')}
        </Button>
      ) : null}
      {canOperate && actions.canCancel ? (
        <Button type='button' variant='outline' onClick={() => setDialog('cancel')}>
          <Ban aria-hidden />
          {t('settlement.paymentCard.cancel')}
        </Button>
      ) : null}
      {canManage && actions.canStorno ? (
        <Button type='button' variant='outline' onClick={() => setDialog('storno')}>
          <Undo2 aria-hidden />
          {t('settlement.paymentCard.storno')}
        </Button>
      ) : null}
    </>
  );

  const docLink = (ref: { id: string; number: string }) => (
    <Link to={FINANCE_PATHS.payment(ref.id)} className='type-mono text-primary hover:underline'>
      {ref.number}
    </Link>
  );
  const partyLabel = payment.direction === 'IN' ? t('settlement.payment.payer') : t('settlement.payment.payee');
  const details: KeyValueItem[] = [
    { id: 'direction', label: t('settlement.paymentCard.fields.direction'), value: t(`settlement.direction.${payment.direction}`) },
    { id: 'method', label: t('settlement.paymentCard.fields.method'), value: t(`settlement.method.${payment.method}`) },
    ...(payment.docType ? [{ id: 'docType', label: t('settlement.paymentCard.fields.docType'), value: t(`settlement.docType.${payment.docType}`) }] : []),
    { id: 'purpose', label: t('settlement.paymentCard.fields.purpose'), value: t(`settlement.purpose.${payment.purpose}`) },
    { id: 'date', label: t('settlement.paymentCard.fields.date'), value: formatDate(payment.date) },
    ...(payment.register
      ? [{ id: 'register', label: t('settlement.paymentCard.fields.register'), value: <Link to={FINANCE_PATHS.register(payment.register.id)} className='text-primary hover:underline'>{payment.register.code} · {payment.register.name}</Link> }]
      : []),
    ...(payment.counterparty
      ? [
          {
            id: 'counterparty',
            label: t('settlement.paymentCard.fields.counterparty'),
            value: (
              <Link to={canRead ? FINANCE_PATHS.counterparty(payment.counterparty.id) : TRADE_PATHS.counterparty(payment.counterparty.id)} className='text-primary hover:underline'>
                {payment.counterparty.name}
              </Link>
            ),
          },
          ...(payment.counterparty.nip ? [{ id: 'nip', label: t('settlement.paymentCard.fields.nip'), value: payment.counterparty.nip, mono: true }] : []),
        ]
      : payment.partyName
        ? [{ id: 'party', label: partyLabel, value: payment.partyName }]
        : []),
    { id: 'description', label: t('settlement.paymentCard.fields.description'), value: payment.description ?? DASH },
    ...(payment.bankReference ? [{ id: 'bankReference', label: t('settlement.paymentCard.fields.bankReference'), value: payment.bankReference, mono: true }] : []),
    ...(payment.splitPayment ? [{ id: 'split', label: t('settlement.paymentCard.fields.splitPayment'), value: t('settlement.paymentCard.fields.yes') }] : []),
    ...(payment.warnings.length > 0
      ? [{ id: 'warnings', label: t('settlement.paymentCard.fields.warnings'), value: <ul className='list-disc pl-4 text-left'>{payment.warnings.map(w => <li key={w}>{t(`settlement.warning.${w}`)}</li>)}</ul> }]
      : []),
    ...(payment.reverses ? [{ id: 'reverses', label: t('settlement.paymentCard.fields.reverses'), value: docLink(payment.reverses) }] : []),
    ...(payment.reversedBy ? [{ id: 'reversedBy', label: t('settlement.paymentCard.fields.reversedBy'), value: docLink(payment.reversedBy) }] : []),
    { id: 'created', label: t('settlement.paymentCard.fields.created'), value: `${formatDateTime(payment.createdAt)} · ${payment.createdByEmail}` },
  ];
  const summary: KeyValueItem[] = [
    { id: 'amount', label: t('settlement.paymentCard.summary.amount'), value: formatMoney(payment.amount) },
    { id: 'allocated', label: t('settlement.paymentCard.summary.allocated'), value: formatMoney(payment.allocated) },
    { id: 'unallocated', label: t('settlement.paymentCard.summary.unallocated'), value: formatMoney(payment.unallocated), total: true, separated: true },
  ];

  // a failed release is shown in its own dialog (once); only a failed PDF lands here
  const banner = fileError;

  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: payment.number,
          monoTitle: true,
          status: (
            <>
              <StatusChip tone='neutral' label={payment.docType ?? t(`settlement.method.${payment.method}`)} size='md' />
              {cancelled ? <StatusChip tone='danger' label={t('settlement.recordStatus.CANCELLED')} size='md' /> : null}
            </>
          ),
          actions: headerActions,
        }}
        above={
          <>
            {cancelled ? (
              <Notice tone='info' layout='banner' title={t('settlement.paymentCard.cancelledTitle')}>
                {t('settlement.paymentCard.cancelledText', {
                  at: payment.cancelledAt ? formatDateTime(payment.cancelledAt) : DASH,
                  who: payment.cancelledByEmail ?? DASH,
                  reason: payment.cancelReason ?? DASH,
                })}
              </Notice>
            ) : null}
            {banner ? (
              <Notice tone='danger' layout='banner' title={toError(banner).title} role='alert'>
                {toError(banner).description}
              </Notice>
            ) : null}
          </>
        }
        aside={
          <Section title={t('settlement.paymentCard.sections.summary')} data-testid='payment-summary'>
            <KeyValueList items={summary} />
          </Section>
        }
      >
        <div className='flex min-w-0 flex-col gap-5'>
          <Section title={t('settlement.paymentCard.sections.details')} data-testid='payment-details'>
            <KeyValueList items={details} />
          </Section>
          <Section title={t('settlement.paymentCard.sections.allocations')} flush data-testid='payment-allocations'>
            <AllocationsTable payment={payment} canRelease={canOperate} onRelease={setReleasing} />
          </Section>
          {canAudit ? <HistorySection payment={payment} /> : null}
        </div>
      </DetailPage>

      <AllocateDialog payment={payment} open={dialog === 'allocate'} onOpenChange={open => !open && setDialog(null)} />
      <PaymentDialog
        open={dialog === 'refund'}
        onOpenChange={open => !open && setDialog(null)}
        direction={payment.direction === 'IN' ? 'OUT' : 'IN'}
        preset={{
          counterpartyId: payment.counterparty?.id,
          purpose: 'COUNTERPARTY',
          amount: payment.unallocated,
          allocations: [{ targetType: 'PAYMENT', targetId: payment.id, amount: payment.unallocated, label: payment.number }],
        }}
      />
      <StornoDialog payment={payment} open={dialog === 'storno'} onOpenChange={open => !open && setDialog(null)} />
      <ReasonDialog
        open={dialog === 'cancel'}
        onOpenChange={open => !open && setDialog(null)}
        title={t('settlement.paymentCard.cancelTitle', { number: payment.number })}
        description={t('settlement.paymentCard.cancelText')}
        confirmLabel={t('settlement.paymentCard.cancelConfirm')}
        destructive
        onConfirm={(reason, idempotencyKey) =>
          cancel.mutateAsync({ id: payment.id, input: { reason }, idempotencyKey }).then(() => {
            toast.success(t('settlement.paymentCard.cancelled', { number: payment.number }));
          })
        }
      />
      <ReasonDialog
        open={releasing !== null}
        onOpenChange={open => !open && setReleasing(null)}
        title={t('settlement.paymentCard.releaseTitle', { number: releasing?.targetNumber ?? '' })}
        description={t('settlement.paymentCard.releaseText', { amount: formatMoney(releasing?.amount ?? '0.00') })}
        confirmLabel={t('settlement.paymentCard.alloc.release')}
        onConfirm={(reason, idempotencyKey) =>
          release.mutateAsync({ id: releasing!.id, input: { reason }, idempotencyKey }).then(() => {
            toast.success(t('settlement.paymentCard.released', { number: releasing!.targetNumber }));
          })
        }
      />
    </>
  );
}

function AllocationsTable({ payment, canRelease, onRelease }: { payment: PaymentView; canRelease: boolean; onRelease: (allocation: AllocationView) => void }) {
  const { t } = useTranslation();
  if (payment.allocations.length === 0) {
    return (
      <div className='px-4 py-6'>
        <p className='type-body-strong'>{t('settlement.paymentCard.alloc.none')}</p>
        <p className='type-body text-muted-foreground'>{t('settlement.paymentCard.alloc.noneHint')}</p>
      </div>
    );
  }
  return (
    <Table aria-label={t('settlement.paymentCard.sections.allocations')}>
      <TableHeader>
        <TableRow>
          <TableHead>{t('settlement.paymentCard.alloc.target')}</TableHead>
          <TableHead className='text-right'>{t('settlement.paymentCard.alloc.amount')}</TableHead>
          <TableHead>{t('settlement.paymentCard.alloc.status')}</TableHead>
          <TableHead>{t('settlement.paymentCard.alloc.origin')}</TableHead>
          <TableHead className='w-28' />
        </TableRow>
      </TableHeader>
      <TableBody>
        {payment.allocations.map(a => {
          const released = a.status === 'RELEASED';
          // the allocation of another payment to this one (a storno) shows that payment, not this card's own number
          const own = a.paymentId === payment.id;
          const counterpart = own
            ? { path: targetPath(a.targetType, a.targetId), number: a.targetNumber, label: targetLabel(t, a) }
            : { path: FINANCE_PATHS.payment(a.paymentId), number: a.paymentNumber, label: t('settlement.targetType.PAYMENT') };
          return (
            <React.Fragment key={a.id}>
              <TableRow data-testid={`allocation-${a.id}`} className={cn(released && 'text-muted-foreground', released && '[&>td]:border-b-0')}>
                <TableCell className='whitespace-normal'>
                  <Link to={counterpart.path} className='type-mono text-primary hover:underline'>
                    {counterpart.number}
                  </Link>
                  <span className='type-caption block text-muted-foreground'>{counterpart.label}</span>
                </TableCell>
                <TableCell className={`text-right tabular-nums ${released ? 'line-through' : ''}`}>{formatMoney(a.amount)}</TableCell>
                <TableCell className='whitespace-normal'>
                  <StatusChip tone={released ? 'muted' : 'success'} label={t(`settlement.allocationStatus.${a.status}`)} />
                </TableCell>
                <TableCell className='whitespace-normal'>
                  {t(`settlement.allocationOrigin.${a.origin}`)}
                  <span className='type-caption block text-muted-foreground'>{formatDateTime(a.createdAt)}</span>
                </TableCell>
                <TableCell className='text-right'>
                  {canRelease && !released && a.actions.canRelease ? (
                    <Button type='button' variant='outline' size='sm' onClick={() => onRelease(a)} aria-label={t('settlement.paymentCard.alloc.releaseFor', { number: counterpart.number })}>
                      {t('settlement.paymentCard.alloc.release')}
                    </Button>
                  ) : null}
                </TableCell>
              </TableRow>
              {released ? (
                <TableRow className='text-muted-foreground'>
                  <TableCell colSpan={5} className='type-caption whitespace-normal pt-0'>
                    {t('settlement.paymentCard.alloc.releasedInfo', {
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
  );
}

const KNOWN_ACTIONS = new Set(['PAYMENT_POSTED', 'PAYMENT_CANCELLED', 'PAYMENT_STORNO', 'WARNINGS_ACKNOWLEDGED', 'ALLOCATION_CREATED', 'ALLOCATION_RELEASED']);

/** The action log of this payment; only for `finance.audit` (the query is not even sent otherwise). */
function HistorySection({ payment }: { payment: PaymentView }) {
  const { t } = useTranslation();
  const query = useFinanceAudit({ entityId: payment.id, size: 50 }, true);
  const entries: AuditEntryView[] = query.data?.content ?? [];
  return (
    <Section title={t('settlement.paymentCard.history.title')} data-testid='payment-history'>
      {query.isError ? (
        <Notice tone='danger' layout='inline' title={t('settlement.paymentCard.history.loadError')} action={<Button variant='outline' size='sm' onClick={() => void query.refetch()}>{t('settlement.paymentCard.history.retry')}</Button>} />
      ) : entries.length === 0 && !query.isLoading ? (
        <p className='type-body text-muted-foreground'>{t('settlement.paymentCard.history.empty')}</p>
      ) : (
        <ol className='flex flex-col gap-3'>
          {entries.map(entry => {
            const reason = typeof entry.details.reason === 'string' ? entry.details.reason : null;
            return (
              <li key={entry.id} className='flex flex-col gap-0.5'>
                <span className='type-body-strong'>{KNOWN_ACTIONS.has(entry.action) ? t(`settlement.paymentCard.history.actions.${entry.action}`) : t('settlement.paymentCard.history.unknown')}</span>
                <span className='type-caption text-muted-foreground'>
                  {formatDateTime(entry.at)} · {entry.actorEmail}
                </span>
                {reason ? <span className='type-body'>{t('settlement.paymentCard.history.reason', { reason })}</span> : null}
              </li>
            );
          })}
        </ol>
      )}
    </Section>
  );
}
