import { useTranslation } from 'react-i18next';

import type { InvoicePaymentFields } from '@/api/billing/direct-invoices-types';
import { fromGrosze, toGrosze } from '@/api/billing/invoice-money';
import type { PurchasePaymentStatus } from '@/api/billing/settlements-types';
import { formatMoney } from '@/lib/format';

import { PaymentStatusChip } from '../../settlements/purchase/PaymentStatusChip';

/** A settlement item: a pro forma, a correction and a cancelled invoice are not (the server sends NOT_APPLICABLE). */
export const isSettlementItem = (invoice: Pick<InvoicePaymentFields, 'paymentStatus'>) =>
  Boolean(invoice.paymentStatus) && invoice.paymentStatus !== 'NOT_APPLICABLE';

/** `open` of an invoice in grosze; negative = owed back to the buyer. */
export const openGrosze = (invoice: Pick<InvoicePaymentFields, 'open'>): bigint => toGrosze(invoice.open) ?? 0n;

/** "5 dni po terminie" / "1 dzień po terminie"; `null` when the invoice is not overdue. */
export function useOverdueText() {
  const { t } = useTranslation();
  return (daysOverdue: number | null | undefined): string | null =>
    (daysOverdue ?? 0) > 0 ? t('settlement.invoicePayments.overdue', { days: t('settlement.days', { count: daysOverdue! }) }) : null;
}

/**
 * Payment state of an invoice in a list row: the status chip (red while overdue), what is left to pay or to refund and
 * how long it is overdue. Nothing for a pro forma, a correction or a cancelled invoice.
 */
export function InvoicePaymentCell({ invoice }: { invoice: InvoicePaymentFields }) {
  const { t } = useTranslation();
  const overdueText = useOverdueText();
  if (!isSettlementItem(invoice)) return <span className='text-muted-foreground'>—</span>;
  const open = openGrosze(invoice);
  const overdue = overdueText(invoice.daysOverdue);
  return (
    <div className='flex flex-col items-start gap-1' data-testid='payment-cell'>
      <PaymentStatusChip status={invoice.paymentStatus as PurchasePaymentStatus} overdue={overdue !== null} />
      {open !== 0n ? (
        <span className='type-caption tabular-nums text-muted-foreground'>
          {open > 0n
            ? t('settlement.invoicePayments.openCell', { amount: formatMoney(fromGrosze(open)) })
            : t('settlement.invoicePayments.refundCell', { amount: formatMoney(fromGrosze(-open)) })}
        </span>
      ) : null}
      {overdue ? <span className='type-caption text-status-danger-fg'>{overdue}</span> : null}
    </div>
  );
}
