import { useNavigate } from '@tanstack/react-router';
import { CircleAlert, CreditCard, Lock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCompleteStripePaymentMutation, usePaymentQuery } from '@/api/billing/payments-queries';
import type { StripeOutcome } from '@/api/billing/payments-types';
import { fixturesEnabled } from '@/api/fixtures-mode';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import { Separator } from '@/components/ui/separator';
import { formatMoney } from '@/lib/format';
import { AuthLayout } from '@/patterns/AuthLayout';
import { StateFrame } from '@/patterns/StateFrame';
import useAuthStore from '@/service/auth/auth-store';

/**
 * SCR-111 Stripe Checkout (test) — demo-only stand-in for the external `checkout.stripe.com` page in fixture
 * mode (84 SCR-111.01–02). Card 4000 0000 0000 0002 simulates a decline.
 */
export function StripeCheckoutScreen({ paymentId }: { paymentId: string }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const payment = usePaymentQuery(paymentId, { poll: false });
  const complete = useCompleteStripePaymentMutation();
  const user = useAuthStore((st) => st.userData);
  // Test card stays prefilled (simulated Stripe page); the payer is the signed-in user, the demo persona only in fixtures.
  const [form, setForm] = React.useState(() =>
    fixturesEnabled() || !user
      ? { email: 'anna.kowalska@bracianowak.pl', card: '4242 4242 4242 4242', exp: '12 / 28', cvc: '123', name: 'Anna Kowalska' }
      : { email: user.email, card: '4242 4242 4242 4242', exp: '12 / 28', cvc: '123', name: `${user.firstName} ${user.lastName}`.trim() },
  );
  const [pending, setPending] = React.useState<StripeOutcome | null>(null);

  const finish = async (outcome: StripeOutcome) => {
    setPending(outcome);
    try {
      await complete.mutateAsync({ paymentId, outcome, cardNumber: form.card });
      void navigate({ to: '/buyer/payments/return', search: { payment: paymentId } });
    } finally {
      setPending(null);
    }
  };

  const field = (key: keyof typeof form, label: string, extra: React.ComponentProps<typeof Input> = {}) => (
    <div className='flex flex-col gap-1.5'>
      <Label htmlFor={`stripe-${key}`}>{label}</Label>
      <Input id={`stripe-${key}`} value={form[key]} onChange={(e) => setForm((f) => ({ ...f, [key]: e.target.value }))} {...extra} />
    </div>
  );

  const footnote = t('buyer.stripe.footer');

  if (payment.isError || (payment.data && payment.data.status !== 'PENDING')) {
    return (
      <AuthLayout footnote={footnote}>
        <StateFrame
          type={payment.isError ? 'notFound' : 'empty'}
          size='section'
          title={payment.isError ? t('buyer.stripe.notFound') : t('buyer.stripe.alreadyDone')}
          actions={<Button onClick={() => void navigate({ to: '/buyer/payments/return', search: { payment: paymentId } })}>{t('buyer.stripe.toResult')}</Button>}
        />
      </AuthLayout>
    );
  }

  return (
    <AuthLayout footnote={footnote}>
      {payment.isPending || !payment.data ? (
        <StateFrame type='loading' size='section' loadingPreset='text' loadingCount={4} />
      ) : (
        <form
          className='flex flex-col gap-4'
          aria-label={t('buyer.stripe.title')}
          onSubmit={(e) => {
            e.preventDefault();
            void finish('success');
          }}
        >
          <div className='flex flex-wrap items-center gap-2'>
            <StatusChip tone='warning' icon={CircleAlert} label={t('buyer.stripe.testMode')} />
            <span className='type-caption text-muted-foreground'>checkout.stripe.com</span>
          </div>
          <p className='type-body text-muted-foreground'>
            {payment.data.sellerName} · {payment.data.orderNumber}
          </p>
          <p className='type-heading-1 tabular-nums' aria-label={t('buyer.stripe.amount')}>
            {formatMoney(payment.data.amount)}
          </p>
          <Separator />
          <div className='grid gap-4 sm:grid-cols-2'>
            {field('email', t('buyer.stripe.email'), { type: 'email', autoComplete: 'email' })}
            {field('card', t('buyer.stripe.card'), { inputMode: 'numeric', autoComplete: 'cc-number', prefix: <CreditCard aria-hidden /> })}
            {field('exp', t('buyer.stripe.expiry'), { autoComplete: 'cc-exp' })}
            {field('cvc', t('buyer.stripe.cvc'), { inputMode: 'numeric', autoComplete: 'cc-csc' })}
            <div className='sm:col-span-2'>{field('name', t('buyer.stripe.name'), { autoComplete: 'cc-name' })}</div>
          </div>
          <p className='type-caption text-muted-foreground'>{t('buyer.stripe.declineHint')}</p>
          <div className='flex flex-col items-start gap-3'>
            <Button type='submit' loading={pending === 'success'} disabled={pending !== null}>
              <Lock aria-hidden />
              {t('buyer.stripe.pay')}
            </Button>
            <Button type='button' variant='ghost' disabled={pending !== null} onClick={() => void finish('cancelled')}>
              {t('buyer.stripe.cancel')}
            </Button>
          </div>
        </form>
      )}
    </AuthLayout>
  );
}
