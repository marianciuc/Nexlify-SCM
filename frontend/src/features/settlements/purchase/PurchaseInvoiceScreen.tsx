import { Link } from '@tanstack/react-router';
import { Ban, Pencil, ReceiptText, Undo2, Wallet } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fromGrosze, toGrosze } from '@/api/billing/invoice-money';
import { useCancelPurchaseInvoice, usePurchaseInvoice } from '@/api/billing/purchase-invoices';
import type { AllocationView, PurchaseCorrectionRef, PurchaseInvoiceView } from '@/api/billing/settlements-types';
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
import { TRADE_PATHS } from '@/features/trade/TradeAccess';
import { useCan } from '@/lib/access';
import { formatDate, formatDateTime, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';
import { DetailPage } from '@/patterns/DetailPage';

import { FINANCE_PATHS } from '../finance-paths';
import { PaymentDialog } from '../payments/PaymentDialog';
import { ReasonDialog } from '../ReasonDialog';

import { PaymentStatusChip } from './PaymentStatusChip';
import { PurchaseCorrectionDialog } from './PurchaseCorrectionDialog';
import { PurchaseInvoiceDialog } from './PurchaseInvoiceDialog';

const DASH = '—';

/** SCR-F08 Faktura zakupu — karta: amounts, due date, payment, corrections and the rozliczenia; "Zapłać", "Korekta", "Edytuj" and "Anuluj fakturę" as the server allows. */
export function PurchaseInvoiceScreen({ invoiceId }: { invoiceId: string }) {
  const { t } = useTranslation();
  const query = usePurchaseInvoice(invoiceId);
  const back = (
    <BackLink to={FINANCE_PATHS.purchaseInvoices} variant='link'>
      {t('settlement.purchase.card.back')}
    </BackLink>
  );
  if (!query.data) {
    const missing = query.isError && isApiError(query.error) && query.error.status === 404;
    return (
      <DetailPage
        header={{ eyebrow: back, title: t('settlement.purchase.card.title') }}
        state={query.isLoading ? { type: 'loading' } : query.isError && !missing ? { type: 'error', onRetry: () => void query.refetch() } : { type: 'notFound' }}
      >
        {null}
      </DetailPage>
    );
  }
  return <PurchaseInvoiceCard key={invoiceId} invoice={query.data} back={back} />;
}

type DialogKind = 'pay' | 'refund' | 'correct' | 'edit' | 'cancel';

function PurchaseInvoiceCard({ invoice, back }: { invoice: PurchaseInvoiceView; back: React.ReactNode }) {
  const { t } = useTranslation();
  const canOperate = useCan('finance.operate');
  const canManage = useCan('payables.manage');
  const canReadFinance = useCan('finance.read');
  const cancel = useCancelPurchaseInvoice();
  const [dialog, setDialog] = React.useState<DialogKind | null>(null);
  const [cancelling, setCancelling] = React.useState<PurchaseCorrectionRef | null>(null);
  const { actions } = invoice;
  const cancelled = invoice.status === 'CANCELLED';
  useCrumbLabel(invoice.number);

  const supplierLink = (
    <Link to={canReadFinance ? FINANCE_PATHS.counterparty(invoice.counterparty.id) : TRADE_PATHS.counterparty(invoice.counterparty.id)} className='text-primary hover:underline'>
      {invoice.counterparty.name}
    </Link>
  );
  const overdue = (invoice.daysOverdue ?? 0) > 0 && !cancelled;
  // a negative open amount is what the supplier owes: shown as "Do zwrotu" and taken as an IN payment allocated to the invoice
  const openGrosze = toGrosze(invoice.open) ?? 0n;
  const refundAmount = fromGrosze(openGrosze < 0n ? -openGrosze : openGrosze);
  const details: KeyValueItem[] = [
    { id: 'supplier', label: t('settlement.purchase.fields.supplier'), value: supplierLink },
    ...(invoice.counterparty.nip ? [{ id: 'nip', label: t('settlement.purchase.card.nip'), value: invoice.counterparty.nip, mono: true }] : []),
    { id: 'issued', label: t('settlement.purchase.fields.issueDate'), value: formatDate(invoice.issueDate) },
    { id: 'received', label: t('settlement.purchase.fields.receivedDate'), value: invoice.receivedDate ? formatDate(invoice.receivedDate) : DASH },
    {
      id: 'due',
      label: t('settlement.purchase.fields.dueDate'),
      value: invoice.dueDate ? (
        <span className='flex flex-col items-end'>
          {formatDate(invoice.dueDate)}
          {overdue ? <span className='type-caption text-status-danger-fg'>{t('settlement.purchase.overdueDays', { days: t('settlement.days', { count: invoice.daysOverdue! }) })}</span> : null}
        </span>
      ) : (
        DASH
      ),
    },
    ...(invoice.ksefNumber ? [{ id: 'ksef', label: t('settlement.purchase.fields.ksef'), value: invoice.ksefNumber, mono: true }] : []),
    ...(invoice.splitPayment ? [{ id: 'split', label: t('settlement.purchase.fields.splitPayment'), value: t('settlement.paymentCard.fields.yes') }] : []),
    ...(invoice.purchaseOrder
      ? [{ id: 'order', label: t('settlement.purchase.card.order'), value: <Link to={TRADE_PATHS.purchaseOrder(invoice.purchaseOrder.id)} className='type-mono text-primary hover:underline'>{invoice.purchaseOrder.number}</Link> }]
      : []),
    { id: 'note', label: t('settlement.purchase.fields.note'), value: invoice.note ?? DASH },
    { id: 'created', label: t('settlement.purchase.card.created'), value: `${formatDateTime(invoice.createdAt)} · ${invoice.createdByEmail}` },
  ];
  const amounts: KeyValueItem[] = [
    { id: 'net', label: t('settlement.purchase.fields.net'), value: formatMoney(invoice.net) },
    { id: 'vat', label: t('settlement.purchase.fields.vat'), value: formatMoney(invoice.vat) },
    { id: 'gross', label: t('settlement.purchase.fields.gross'), value: formatMoney(invoice.gross) },
    ...((toGrosze(invoice.adjustments) ?? 0n) !== 0n ? [{ id: 'adjustments', label: t('settlement.purchase.card.adjustments'), value: formatMoney(invoice.adjustments) }] : []),
    ...(!cancelled
      ? [
          { id: 'payable', label: t('settlement.purchase.card.payable'), value: formatMoney(invoice.payable), separated: true },
          { id: 'settled', label: t('settlement.purchase.card.settled'), value: formatMoney(invoice.settled) },
          openGrosze < 0n
            ? { id: 'open', label: t('settlement.purchase.card.refund'), value: formatMoney(refundAmount), total: true, separated: true }
            : { id: 'open', label: t('settlement.purchase.card.open'), value: formatMoney(invoice.open), total: true, separated: true },
        ]
      : []),
  ];

  const headerActions = (
    <>
      {canOperate && actions.canPay ? (
        <Button type='button' onClick={() => setDialog('pay')}>
          <Wallet aria-hidden />
          {t('settlement.purchase.card.pay')}
        </Button>
      ) : null}
      {canOperate && actions.canRefund ? (
        <Button type='button' onClick={() => setDialog('refund')}>
          <Undo2 aria-hidden />
          {t('settlement.purchase.card.refundAction')}
        </Button>
      ) : null}
      {canManage && actions.canCorrect ? (
        <Button type='button' variant='outline' onClick={() => setDialog('correct')}>
          <ReceiptText aria-hidden />
          {t('settlement.purchase.card.correct')}
        </Button>
      ) : null}
      {canManage && actions.canEdit ? (
        <Button type='button' variant='outline' onClick={() => setDialog('edit')}>
          <Pencil aria-hidden />
          {t('settlement.purchase.card.edit')}
        </Button>
      ) : null}
      {canManage && actions.canCancel ? (
        <Button type='button' variant='outline' onClick={() => setDialog('cancel')}>
          <Ban aria-hidden />
          {t('settlement.purchase.card.cancel')}
        </Button>
      ) : null}
    </>
  );

  const cancelTarget = cancelling ?? invoice;
  return (
    <>
      <DetailPage
        header={{
          eyebrow: back,
          title: invoice.number,
          monoTitle: true,
          status: cancelled ? <StatusChip tone='danger' label={t('settlement.purchase.status.CANCELLED')} size='md' /> : <PaymentStatusChip status={invoice.paymentStatus} overdue={overdue} />,
          actions: headerActions,
        }}
        above={
          cancelled ? (
            <Notice tone='info' layout='banner' title={t('settlement.purchase.card.cancelledTitle')}>
              {t('settlement.purchase.card.cancelledText', { at: invoice.cancelledAt ? formatDateTime(invoice.cancelledAt) : DASH, reason: invoice.cancelReason ?? DASH })}
            </Notice>
          ) : undefined
        }
        aside={
          <Section title={t('settlement.purchase.card.sections.amounts')} data-testid='purchase-amounts'>
            <KeyValueList items={amounts} />
          </Section>
        }
      >
        <div className='flex min-w-0 flex-col gap-5'>
          <Section title={t('settlement.purchase.card.sections.details')} data-testid='purchase-details'>
            <KeyValueList items={details} />
          </Section>
          {invoice.corrections.length > 0 ? (
            <Section title={t('settlement.purchase.card.sections.corrections')} flush>
              <CorrectionsTable corrections={invoice.corrections} onCancel={canManage && actions.canCancel && !cancelled ? setCancelling : undefined} />
            </Section>
          ) : null}
          {canReadFinance ? (
            <Section title={t('settlement.purchase.card.sections.allocations')} flush data-testid='purchase-allocations'>
              <AllocationsTable allocations={invoice.allocations} />
            </Section>
          ) : null}
        </div>
      </DetailPage>

      <PaymentDialog
        open={dialog === 'pay'}
        onOpenChange={open => !open && setDialog(null)}
        direction='OUT'
        preset={{
          counterpartyId: invoice.counterparty.id,
          purpose: 'COUNTERPARTY',
          amount: invoice.open,
          allocations: [{ targetType: 'PURCHASE_INVOICE', targetId: invoice.id, amount: invoice.open }],
        }}
      />
      <PaymentDialog
        open={dialog === 'refund'}
        onOpenChange={open => !open && setDialog(null)}
        direction='IN'
        preset={{
          counterpartyId: invoice.counterparty.id,
          purpose: 'COUNTERPARTY',
          amount: refundAmount,
          allocations: [{ targetType: 'PURCHASE_INVOICE', targetId: invoice.id, amount: refundAmount, label: invoice.number }],
        }}
      />
      <PurchaseCorrectionDialog invoice={invoice} open={dialog === 'correct'} onOpenChange={open => !open && setDialog(null)} />
      <PurchaseInvoiceDialog invoice={invoice} open={dialog === 'edit'} onOpenChange={open => !open && setDialog(null)} />
      <ReasonDialog
        open={dialog === 'cancel' || cancelling !== null}
        onOpenChange={open => {
          if (!open) {
            setDialog(null);
            setCancelling(null);
          }
        }}
        title={cancelling ? t('settlement.purchase.card.cancelCorrectionTitle', { number: cancelling.number }) : t('settlement.purchase.card.cancelTitle', { number: invoice.number })}
        description={cancelling ? t('settlement.purchase.card.cancelCorrectionText') : t('settlement.purchase.card.cancelText')}
        confirmLabel={cancelling ? t('settlement.purchase.card.cancelCorrectionConfirm') : t('settlement.purchase.card.cancel')}
        destructive
        onConfirm={(reason, idempotencyKey) =>
          cancel.mutateAsync({ id: cancelTarget.id, input: { reason }, idempotencyKey }).then(() => {
            toast.success(t(cancelling ? 'settlement.purchase.card.correctionCancelled' : 'settlement.purchase.card.cancelled', { number: cancelTarget.number }));
          })
        }
      />
    </>
  );
}

function CorrectionsTable({ corrections, onCancel }: { corrections: PurchaseCorrectionRef[]; onCancel?: (correction: PurchaseCorrectionRef) => void }) {
  const { t } = useTranslation();
  return (
    <Table aria-label={t('settlement.purchase.card.sections.corrections')}>
      <TableHeader>
        <TableRow>
          <TableHead>{t('settlement.purchase.fields.number')}</TableHead>
          <TableHead>{t('settlement.purchase.fields.issueDate')}</TableHead>
          <TableHead className='text-right'>{t('settlement.purchase.fields.gross')}</TableHead>
          <TableHead>{t('settlement.purchase.correction.reason')}</TableHead>
          <TableHead className='w-28' />
        </TableRow>
      </TableHeader>
      <TableBody>
        {corrections.map(c => {
          const gone = c.status === 'CANCELLED';
          return (
            <TableRow key={c.id} className={cn(gone && 'text-muted-foreground')}>
              <TableCell className='type-mono'>
                {c.number}
                {gone ? <StatusChip tone='muted' label={t('settlement.purchase.status.CANCELLED')} /> : null}
              </TableCell>
              <TableCell>{formatDate(c.issueDate)}</TableCell>
              <TableCell className={cn('text-right tabular-nums', gone && 'line-through')}>{formatMoney(c.gross)}</TableCell>
              <TableCell className='whitespace-normal'>{c.reason}</TableCell>
              <TableCell className='text-right'>
                {onCancel && !gone ? (
                  <Button type='button' variant='outline' size='sm' onClick={() => onCancel(c)} aria-label={t('settlement.purchase.card.cancelCorrectionFor', { number: c.number })}>
                    {t('settlement.purchase.card.cancelCorrectionShort')}
                  </Button>
                ) : null}
              </TableCell>
            </TableRow>
          );
        })}
      </TableBody>
    </Table>
  );
}

function AllocationsTable({ allocations }: { allocations: AllocationView[] }) {
  const { t } = useTranslation();
  if (allocations.length === 0) {
    return (
      <div className='px-4 py-6'>
        <p className='type-body-strong'>{t('settlement.purchase.card.allocNone')}</p>
        <p className='type-body text-muted-foreground'>{t('settlement.purchase.card.allocNoneHint')}</p>
      </div>
    );
  }
  return (
    <Table aria-label={t('settlement.purchase.card.sections.allocations')}>
      <TableHeader>
        <TableRow>
          <TableHead>{t('settlement.purchase.card.allocPayment')}</TableHead>
          <TableHead className='text-right'>{t('settlement.paymentCard.alloc.amount')}</TableHead>
          <TableHead>{t('settlement.paymentCard.alloc.status')}</TableHead>
          <TableHead>{t('settlement.paymentCard.alloc.origin')}</TableHead>
        </TableRow>
      </TableHeader>
      <TableBody>
        {allocations.map(a => {
          const released = a.status === 'RELEASED';
          return (
            <TableRow key={a.id} className={cn(released && 'text-muted-foreground')}>
              <TableCell className='whitespace-normal'>
                <Link to={FINANCE_PATHS.payment(a.paymentId)} className='type-mono text-primary hover:underline'>
                  {a.paymentNumber}
                </Link>
                <span className='type-caption block text-muted-foreground'>{formatDate(a.paymentDate)}</span>
              </TableCell>
              <TableCell className={cn('text-right tabular-nums', released && 'line-through')}>{formatMoney(a.amount)}</TableCell>
              <TableCell className='whitespace-normal'>
                <StatusChip tone={released ? 'muted' : 'success'} label={t(`settlement.allocationStatus.${a.status}`)} />
              </TableCell>
              <TableCell className='whitespace-normal'>{t(`settlement.allocationOrigin.${a.origin}`)}</TableCell>
            </TableRow>
          );
        })}
      </TableBody>
    </Table>
  );
}
