import { useNavigate } from '@tanstack/react-router';
import { CircleCheck, CircleSlash, CircleX, Upload } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { downloadInvoicePdf } from '@/api/billing/invoice-pdf';
import { usePaymentQuery } from '@/api/billing/payments-queries';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { usePurchaseOrderQuery } from '@/api/orders/purchase-queries';
import { Notice } from '@/components/feedback/Notice';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { toast } from '@/components/overlays/toast';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Card } from '@/components/ui/card';
import { formatDateTime, formatMoney } from '@/lib/format';
import { cn } from '@/lib/utils';
import { StateFrame } from '@/patterns/StateFrame';


import { PayOrderDialog } from './PayOrderDialog';

/** SCR-112 Wynik płatności (84 SCR-112.01–02): waiting for the bank webhook (L), success, failure (X), cancel (S2). */
export function PaymentResultScreen({ paymentId }: { paymentId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const payment = usePaymentQuery(paymentId);
  const p = payment.data;
  const order = usePurchaseOrderQuery(p?.orderId ?? '');
  const retry = useUrlDialog('DLG-108');

  if (!paymentId || payment.isError) {
    return (
      <StateFrame
        type='notFound'
        title={t('buyer.paymentResult.notFound')}
        onBack={() => void navigate({ to: '/buyer/orders' })}
      />
    );
  }

  if (payment.isPending || !p || p.status === 'PENDING' || p.status === 'PROCESSING') {
    return (
      <div className='flex flex-col gap-6'>
        <Notice align='center' tone='info' title={t('buyer.paymentResult.waiting.title')} description={t('buyer.paymentResult.waiting.description')} />
        <StateFrame type='loading' loadingPreset='card' loadingCount={1} />
        <StateFrame type='loading' loadingPreset='row' loadingCount={2} />
      </div>
    );
  }

  const goToOrder = () => void navigate({ to: '/buyer/orders/$orderId', params: { orderId: p.orderId } });
  const success = p.status === 'SUCCEEDED';
  const failed = p.status === 'FAILED';
  const Icon = success ? CircleCheck : failed ? CircleX : CircleSlash;
  const state = success ? 'success' : failed ? 'failed' : 'cancelled';

  return (
    <div className='flex flex-col gap-6'>
      {success && p.partial ? (
        <Notice align='center' tone='success' title={t('buyer.paymentResult.partial.title')} description={t('buyer.paymentResult.partial.description', { invoice: p.invoiceNumber, amount: formatMoney(p.amount) })} />
      ) : failed ? (
        <Notice align='center' tone='danger' title={t('buyer.paymentResult.failed.title')} description={t('buyer.paymentResult.failed.banner')} />
      ) : !success ? (
        <Notice align='center' tone='warning' title={t('buyer.paymentResult.cancelled.title')} description={t('buyer.paymentResult.cancelled.banner')} />
      ) : null}
      <Card className='mx-auto w-full max-w-100 gap-0 rounded-lg p-0 shadow-none'>
        <section aria-labelledby='scr112-title' className='flex flex-col items-center gap-2 px-6 pt-14 pb-12 text-center'>
          <span
            aria-hidden
            className={cn(
              'mb-2 flex size-10 items-center justify-center rounded-full',
              success ? 'bg-muted text-foreground' : failed ? 'bg-status-danger-bg text-status-danger-fg' : 'bg-status-warning-bg text-status-warning-fg'
            )}
          >
            <Icon className='size-5' />
          </span>
          <h1 id='scr112-title' className='type-heading-3'>
            {t(`buyer.paymentResult.${state}.title`)}
          </h1>
          <p className='type-body max-w-[300px] text-muted-foreground'>
            {t(`buyer.paymentResult.${state}.description`, { amount: formatMoney(p.amount), order: p.orderNumber })}
          </p>
          <div className='mt-2 flex flex-wrap justify-center gap-2'>
            {success ? (
              <>
                <Button size='sm' onClick={goToOrder}>
                  {t('buyer.paymentResult.toOrder')}
                </Button>
                <Button
                  size='sm'
                  variant='outline'
                  disabled={!p.invoiceNumber}
                  onClick={() => {
                    toast.info(t('buyer.paymentResult.downloading'));
                    // The receipt is the paid invoice's PDF (billing `GET /invoices/{id}/pdf`); fixtures have no file.
                    if (!fixturesEnabled() && p.invoiceNumber)
                      downloadInvoicePdf(p.invoiceNumber).catch(() => toast.error(t('shell.pdf.errorTitle')));
                  }}
                >
                  <Upload aria-hidden />
                  {t('buyer.paymentResult.receipt')}
                </Button>
              </>
            ) : (
              <>
                <Button size='sm' onClick={retry.openDialog} disabled={!order.data}>
                  {t('buyer.paymentResult.retry')}
                </Button>
                <Button size='sm' variant='outline' onClick={goToOrder}>
                  {t('buyer.paymentResult.toOrder')}
                </Button>
              </>
            )}
          </div>
        </section>
        <div className='px-4 pb-4'>
          <KeyValueList
            items={[
              {
                id: 'method',
                label: t('buyer.paymentResult.method'),
                value: t(`buyer.paymentResult.methods.${p.method}`, { last4: p.cardLast4 ?? '4242' }),
              },
              { id: 'date', label: t('buyer.paymentResult.date'), value: formatDateTime(p.completedAt ?? p.createdAt) },
              { id: 'invoice', label: t('buyer.paymentResult.invoice'), value: p.invoiceNumber, mono: true },
              {
                id: 'status',
                label: t('buyer.paymentResult.status'),
                value: success ? (
                  <StatusChip machine='invoice' status={p.partial ? 'PARTIALLY_PAID' : 'PAID'} />
                ) : (
                  <StatusChip machine='invoice' status='ISSUED' label={t('buyer.paymentResult.unpaid')} />
                ),
              },
            ]}
          />
        </div>
      </Card>
      <PayOrderDialog open={retry.open} onOpenChange={retry.onOpenChange} order={order.data} />
    </div>
  );
}
