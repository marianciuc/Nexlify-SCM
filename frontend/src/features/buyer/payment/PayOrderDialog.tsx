import { useNavigate } from '@tanstack/react-router';
import { ArrowRight, Banknote, CreditCard, Landmark, Lock, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCreatePaymentMutation } from '@/api/billing/payments-queries';
import type { PaymentMethod } from '@/api/billing/payments-types';
import { fromGrosze, toGrosze } from '@/api/catalog/offers-pricing';
import { newIdempotencyKey } from '@/api/http';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import { InfoNote } from '@/components/feedback/Notice';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { FormDialog } from '@/components/overlays/FormDialog';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { formatMoney } from '@/lib/format';

import { apiErrorCopy, errorCodeLabel, type ApiErrorCopy } from '../shared/api-error';
import { TotalsList } from '../shared/TotalsList';

export const MIN_PARTIAL_PAYMENT = '100.00';

export interface PayOrderDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  order: PurchaseOrder | null | undefined;
}

const balanceOf = (order: PurchaseOrder) => fromGrosze(Math.max(0, toGrosze(order.totalGross) - toGrosze(order.paidGross)));
const parseAmount = (value: string) => {
  const n = Number(value.replace(/\s|\u00a0/g, '').replace(',', '.'));
  return Number.isFinite(n) && n > 0 ? n.toFixed(2) : null;
};

/** DLG-108 Opłać zamówienie: balance (GOODS + TRANSPORT), whole / part, Stripe methods (X: 422 / 409). */
export function PayOrderDialog({ open, onOpenChange, order }: PayOrderDialogProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const create = useCreatePaymentMutation();
  const [scope, setScope] = React.useState<'full' | 'part'>('full');
  const [partial, setPartial] = React.useState('');
  const [method, setMethod] = React.useState<PaymentMethod>('card');
  const [error, setError] = React.useState<ApiErrorCopy | null>(null);
  const [fieldError, setFieldError] = React.useState<string | null>(null);

  React.useEffect(() => {
    if (open) {
      setScope('full');
      setPartial('');
      setMethod('card');
      setError(null);
      setFieldError(null);
    }
  }, [open]);

  if (!order) return null;
  const balance = balanceOf(order);
  const goods = order.invoices.find((i) => i.kind === 'GOODS');
  const transport = order.invoices.find((i) => i.kind === 'TRANSPORT');
  const open_ = (inv?: PurchaseOrder['invoices'][number]) => (inv ? fromGrosze(toGrosze(inv.gross) - toGrosze(inv.paid)) : '0.00');

  const payByTransfer = () => {
    onOpenChange(false);
    // DLG-109 lives on SCR-110 (invoice detail).
    void navigate({ href: `/buyer/invoices/${encodeURIComponent(goods?.number ?? '')}?dialog=DLG-109` });
  };

  const submit = async () => {
    setError(null);
    setFieldError(null);
    if (method === 'transfer') return payByTransfer();
    const amount = scope === 'full' ? balance : parseAmount(partial);
    if (!amount || toGrosze(amount) < toGrosze(MIN_PARTIAL_PAYMENT)) {
      setFieldError(t('buyer.pay.partMin', { min: formatMoney(MIN_PARTIAL_PAYMENT) }));
      return;
    }
    try {
      const payment = await create.mutateAsync({ input: { orderId: order.id, amount, method }, idempotencyKey: newIdempotencyKey() });
      // Leaving the page drops `?dialog=` with it; closing first would race two navigations.
      void navigate({ to: '/buyer/payments/stripe', search: { payment: payment.id } });
    } catch (e) {
      setError(apiErrorCopy(t, e, { balance: formatMoney(balance) }));
    }
  };

  const invoiceNumber = goods?.number ?? '';

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('buyer.pay.title')}
      description={t('buyer.pay.subtitle', { order: order.number, seller: order.seller.name, invoice: invoiceNumber })}
      submitLabel={
        <>
          <ArrowRight aria-hidden />
          {method === 'transfer' ? t('buyer.pay.transferData') : t('buyer.pay.submit')}
        </>
      }
      submitting={create.isPending}
      error={error ? { title: error.title, description: <span className='type-mono'>{errorCodeLabel(error)}</span> } : null}
      footerStart={
        <Button type='button' variant='outline' onClick={payByTransfer}>
          <Banknote aria-hidden />
          {t('buyer.pay.byTransfer')}
        </Button>
      }
      onSubmit={() => void submit()}
    >
      <TotalsList
        rows={[
          { id: 'goods', label: t('buyer.pay.goods'), value: formatMoney(open_(goods)) },
          { id: 'transport', label: t('buyer.pay.transport'), value: formatMoney(open_(transport)) },
          { id: 'pending', label: t('buyer.pay.pending'), value: formatMoney('0.00') },
        ]}
        totals={[{ id: 'due', label: t('buyer.pay.due'), value: formatMoney(balance) }]}
      />
      <fieldset className='flex flex-col gap-2'>
        <legend className='type-body-strong mb-2'>{t('buyer.pay.amount')}</legend>
        <RadioCardGroup value={scope} onValueChange={(v) => setScope(v as 'full' | 'part')} className='grid gap-3 sm:grid-cols-2'>
          <RadioCard value='full' icon={Truck} title={t('buyer.pay.full')} description={formatMoney(balance)} />
          <RadioCard value='part' icon={Truck} title={t('buyer.pay.part')} description={t('buyer.pay.partHint', { min: formatMoney(MIN_PARTIAL_PAYMENT) })} />
        </RadioCardGroup>
        {scope === 'part' ? (
          <div className='flex flex-col gap-1.5'>
            <Label htmlFor='dlg108-amount'>{t('buyer.pay.partLabel')}</Label>
            <Input
              id='dlg108-amount'
              inputMode='decimal'
              value={partial}
              onChange={(e) => setPartial(e.target.value)}
              suffix='zł'
              aria-invalid={Boolean(fieldError) || undefined}
              aria-describedby={fieldError ? 'dlg108-amount-error' : undefined}
              className='max-w-[220px]'
            />
            {fieldError ? (
              <p id='dlg108-amount-error' className='type-caption text-destructive'>
                {fieldError}
              </p>
            ) : null}
          </div>
        ) : null}
      </fieldset>
      <fieldset className='flex flex-col gap-2'>
        <legend className='type-body-strong mb-2'>{t('buyer.pay.method')}</legend>
        <RadioCardGroup value={method} onValueChange={(v) => setMethod(v as PaymentMethod)} className='grid gap-3 sm:grid-cols-3'>
          <RadioCard value='card' icon={CreditCard} title={t('buyer.pay.methods.card')} description={t('buyer.pay.methods.cardHint')} />
          <RadioCard value='p24' icon={Landmark} title={t('buyer.pay.methods.p24')} description={t('buyer.pay.methods.p24Hint')} />
          <RadioCard value='transfer' icon={Banknote} title={t('buyer.pay.methods.transfer')} description={t('buyer.pay.methods.transferHint')} />
        </RadioCardGroup>
      </fieldset>
      <InfoNote icon={Lock}>{t('buyer.pay.stripeHint')}</InfoNote>
    </FormDialog>
  );
}
