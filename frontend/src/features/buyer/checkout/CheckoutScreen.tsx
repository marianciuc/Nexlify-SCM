import { Link, useNavigate } from '@tanstack/react-router';
import { Check, Clock, Plus, ShoppingCart } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import { newIdempotencyKey } from '@/api/http';
import { BUYER_COMPANY } from '@/api/orders/purchase-fixtures';
import {
  DeliveryQuoteChangedError,
  useCheckoutQuoteQuery,
  useDeliveryLocationsQuery,
  usePlaceOrdersMutation,
} from '@/api/orders/purchase-queries';
import type { SellerDeliveryQuote } from '@/api/orders/purchase-types';
import { InfoNote, Notice } from '@/components/feedback/Notice';
import { DetailLayout } from '@/components/layout/DetailLayout';
import { PageHeader } from '@/components/layout/PageHeader';
import { Section } from '@/components/layout/Section';
import { BackLink } from '@/components/navigation/BackLink';
import { ConfirmDialog } from '@/components/overlays/ConfirmDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Label } from '@/components/ui/label';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { formatMoney } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';
import useAuthStore from '@/service/auth/auth-store';
import { useCartStore } from '@/service/cart/cart-store';

import { apiErrorCopy, errorCodeLabel, type ApiErrorCopy } from '../shared/api-error';
import { TotalsList } from '../shared/TotalsList';

import { DeliveryCostDialog } from './DeliveryCostDialog';
import { SellerDeliveryCard } from './SellerDeliveryCard';

/** SCR-105 Zamówienie (checkout) — 84 SCR-105.01–06, DLG-102, DLG-103. */
export function CheckoutScreen() {
  const buyerName = useAuthStore((s) => s.userData?.companyName) || (fixturesEnabled() ? BUYER_COMPANY : '');
  const { t } = useTranslation();
  const navigate = useNavigate();
  const items = useCartStore((s) => s.items);
  const clearCart = useCartStore((s) => s.clearCart);
  const lines = React.useMemo(() => items.map((i) => ({ offerId: i.offerId, quantity: i.quantity })), [items]);
  const locations = useDeliveryLocationsQuery();
  const [locationId, setLocationId] = React.useState<string>();
  const effectiveLocation = locationId ?? locations.data?.[0]?.id;
  const quote = useCheckoutQuoteQuery(lines, effectiveLocation);
  const place = usePlaceOrdersMutation();
  const [windows, setWindows] = React.useState<Record<string, string>>({});
  const [details, setDetails] = React.useState<SellerDeliveryQuote | null>(null);
  const [changed, setChanged] = React.useState<DeliveryQuoteChangedError | null>(null);
  const [error, setError] = React.useState<ApiErrorCopy | null>(null);

  const q = quote.data;
  const windowFor = (sq: SellerDeliveryQuote) => windows[sq.sellerId] ?? sq.defaultWindowId;

  const submit = async (acceptChangedQuote = false) => {
    if (!q || !effectiveLocation) return;
    setError(null);
    try {
      const result = await place.mutateAsync({
        input: {
          locationId: effectiveLocation,
          lines,
          windows: Object.fromEntries(q.quotes.map((sq) => [sq.sellerId, windowFor(sq)])),
          quoteIds: q.quotes.map((sq) => sq.quoteId),
          acceptChangedQuote,
        },
        idempotencyKey: newIdempotencyKey(),
      });
      setChanged(null);
      toast.success(t('buyer.checkoutPage.placedToast', { count: result.orders.length }));
      await navigate({ to: '/buyer/checkout/done', search: { group: result.checkoutGroupId } });
      clearCart();
    } catch (e) {
      if (e instanceof DeliveryQuoteChangedError) {
        setChanged(e);
        const c = e.changes[0]!;
        setError({
          ...apiErrorCopy(t, e, { new: formatMoney(c.newPrice), old: formatMoney(c.oldPrice) }),
          description: t('buyer.errors.DELIVERY_QUOTE_CHANGED.description', { new: formatMoney(c.newPrice), old: formatMoney(c.oldPrice) }),
        });
        return;
      }
      setError(apiErrorCopy(t, e, { count: 2 }));
    }
  };

  const header = (
    <PageHeader
      type='list'
      eyebrow={
        <BackLink to='/buyer/cart' variant='link'>{t('buyer.checkoutPage.back')}</BackLink>
      }
      title={t('buyer.checkoutPage.title')}
      subtitle={t('buyer.checkoutPage.subtitle')}
    />
  );

  if (items.length === 0) {
    return (
      <div className='flex min-w-0 flex-col gap-6'>
        {header}
        <StateFrame
          type='empty'
          icon={ShoppingCart}
          title={t('buyer.basket.empty.title')}
          description={t('buyer.basket.empty.description')}
          actions={
            <Link to='/buyer/catalog' className={buttonVariants()}>
              {t('buyer.basket.empty.cta')}
            </Link>
          }
        />
      </div>
    );
  }

  const loadingQuote = quote.isPending || locations.isPending;
  const allFallback = q ? q.quotes.length > 0 && q.quotes.every((sq) => sq.fallback) : false;
  const sellers = q?.quotes.length ?? new Set(items.map((i) => i.sellerId)).size;

  return (
    <div className='flex min-w-0 flex-col gap-6'>
      {header}
      {loadingQuote ? (
        <Notice align='center' tone='info' title={t('buyer.checkoutPage.quoting.title')} description={t('buyer.checkoutPage.quoting.description', { count: sellers })} />
      ) : null}
      {error ? (
        <Notice align='center' tone='danger' title={`${error.title} (${errorCodeLabel(error)})`} description={error.description} />
      ) : allFallback ? (
        <Notice align='center' tone='warning' title={t('buyer.checkoutPage.fallback.title')} description={t('buyer.checkoutPage.fallback.description')} />
      ) : null}
      {quote.isError ? (
        <StateFrame type='error' description={apiErrorCopy(t, quote.error).description} onRetry={() => void quote.refetch()} />
      ) : loadingQuote || !q ? (
        <StateFrame type='loading' loadingPreset='card' loadingCount={3} />
      ) : (
        <DetailLayout
          stickyAside
          asideLabel={t('buyer.totals.summary')}
          aside={
            <Section title={t('buyer.totals.summary')}>
              <div className='flex flex-col gap-4'>
                <TotalsList
                  rows={[
                    { id: 'goods', label: t('buyer.totals.goodsNet'), value: formatMoney(q.goodsNet) },
                    { id: 'delivery', label: t('buyer.checkoutPage.deliveryFor', { count: q.quotes.length }), value: formatMoney(q.deliveryNet) },
                  ]}
                  totals={[
                    { id: 'net', label: t('buyer.totals.net'), value: formatMoney(q.totalNet) },
                    { id: 'vat', label: t('buyer.totals.vat'), value: formatMoney(q.vat) },
                    { id: 'gross', label: t('buyer.totals.gross'), value: formatMoney(q.totalGross) },
                  ]}
                />
                <InfoNote icon={Clock}>{t('buyer.checkoutPage.ordersHint', { count: q.quotes.length })}</InfoNote>
                <Button className='self-start' loading={place.isPending} onClick={() => void submit()}>
                  <Check aria-hidden />
                  {t('buyer.checkoutPage.submit')}
                </Button>
              </div>
            </Section>
          }
        >
          <Section title={t('buyer.checkoutPage.address')}>
            <div className='flex flex-col items-start gap-2'>
              <Label htmlFor='scr105-location'>{t('buyer.checkoutPage.location')}</Label>
              <Select value={effectiveLocation} onValueChange={setLocationId}>
                <SelectTrigger id='scr105-location' className='w-full max-w-[340px]'>
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {(locations.data ?? []).map((l) => (
                    <SelectItem key={l.id} value={l.id}>
                      {l.name} — {l.address}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
              {/* SCR-105.02 → SCR-805 Lokalizacje (company workspace). */}
              <Button variant='ghost' className='mt-1' onClick={() => void navigate({ href: '/company/locations' })}>
                <Plus aria-hidden />
                {t('buyer.checkoutPage.addLocation')}
              </Button>
            </div>
          </Section>
          {q.quotes.map((sq) => (
            <SellerDeliveryCard
              key={sq.sellerId}
              quote={sq}
              windowId={windowFor(sq)}
              onWindowChange={(id) => setWindows((prev) => ({ ...prev, [sq.sellerId]: id }))}
              onShowDetails={() => setDetails(sq)}
            />
          ))}
        </DetailLayout>
      )}
      <DeliveryCostDialog open={Boolean(details)} onOpenChange={(o) => !o && setDetails(null)} quote={details} buyerName={buyerName} />
      <ConfirmDialog
        open={Boolean(changed)}
        onOpenChange={(o) => !o && setChanged(null)}
        title={t('buyer.quoteChanged.title')}
        description={
          changed
            ? t('buyer.quoteChanged.description', {
                seller: changed.changes[0]!.sellerName,
                new: formatMoney(changed.changes[0]!.newPrice),
                old: formatMoney(changed.changes[0]!.oldPrice),
              })
            : ''
        }
        confirmLabel={t('buyer.quoteChanged.accept')}
        cancelLabel={t('buyer.quoteChanged.back')}
        onConfirm={() => submit(true)}
      />
    </div>
  );
}
