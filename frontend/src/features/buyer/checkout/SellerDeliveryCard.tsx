import { CircleAlert, Info } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { SellerDeliveryQuote } from '@/api/orders/purchase-types';
import { deliveryCarrierLabel } from '@/components/domain/orders/delivery-carrier';
import { DeliveryWindowGroup, DeliveryWindowOption } from '@/components/domain/orders/DeliveryWindowOption';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { StatusChip } from '@/components/status/StatusChip';
import { TierBadge } from '@/components/status/TierBadge';
import { Button } from '@/components/ui/button';
import { formatMoney, formatWeekdayDate } from '@/lib/format';

export interface SellerDeliveryCardProps {
  quote: SellerDeliveryQuote;
  windowId: string;
  onWindowChange: (windowId: string) => void;
  onShowDetails: () => void;
}

/** SCR-105 seller card: vehicle, earliest date, delivery windows with risk (SCR-105.03), price + DLG-102 link. */
export function SellerDeliveryCard({ quote, windowId, onWindowChange, onShowDetails }: SellerDeliveryCardProps) {
  const { t } = useTranslation();
  const selected = quote.windows.find((w) => w.id === windowId);
  return (
    <Section
      title={t('buyer.checkoutPage.sellerTitle', { seller: quote.sellerName, count: quote.linesCount })}
      actions={selected ? <TierBadge scale='delivery' level={selected.risk} /> : null}
    >
      <div className='flex flex-col gap-4'>
        <KeyValueList
          items={[
            { id: 'carrier', label: t('common.deliveryCarrier.label'), value: deliveryCarrierLabel(t, quote.delivery) },
            { id: 'vehicle', label: t('buyer.checkoutPage.vehicle'), value: quote.vehicle },
            { id: 'earliest', label: t('buyer.checkoutPage.earliest'), value: formatWeekdayDate(quote.earliestDate) },
          ]}
        />
        <DeliveryWindowGroup
          value={windowId}
          onValueChange={onWindowChange}
          aria-label={t('buyer.checkoutPage.windowsLabel', { seller: quote.sellerName })}
          className='grid grid-cols-2 gap-3 sm:grid-cols-[repeat(auto-fill,minmax(152px,1fr))]'
        >
          {quote.windows.map((w) => (
            <DeliveryWindowOption key={w.id} value={w.id} start={w.start} end={w.end} risk={w.risk} surcharge={w.surcharge} unavailable={!w.available} />
          ))}
        </DeliveryWindowGroup>
        <div className='flex flex-wrap items-center gap-x-6 gap-y-2'>
          <span className='type-body-strong'>{t('buyer.checkoutPage.deliveryPrice', { price: formatMoney(quote.price) })}</span>
          {quote.fallback ? <StatusChip tone='warning' icon={CircleAlert} label={t('buyer.checkoutPage.estimated')} /> : null}
          <Button type='button' variant='link' size='sm' className='h-auto px-0 has-[>svg]:px-0' onClick={onShowDetails}>
            <Info aria-hidden />
            {t('buyer.checkoutPage.costDetails')}
          </Button>
        </div>
      </div>
    </Section>
  );
}
