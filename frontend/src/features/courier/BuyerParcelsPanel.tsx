import { ExternalLink } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useOrderParcelsQuery, type OrderParcelView } from '@/api/logistics/courier';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { formatDateTime } from '@/lib/format';

import { CourierStatusChip } from './CourierStatusChip';
import { CourierTimeline } from './CourierTimeline';

function ParcelCard({ parcel }: { parcel: OrderParcelView }) {
  const { t } = useTranslation();
  return (
    <div data-testid='buyer-parcel' className='flex flex-col gap-3'>
      <KeyValueList
        items={[
          { id: 'status', label: t('courier.buyer.status'), value: <CourierStatusChip status={parcel.status} /> },
          { id: 'number', label: t('courier.buyer.parcel'), value: parcel.number, mono: true },
          { id: 'service', label: t('courier.buyer.service'), value: t(`courier.service.${parcel.service}`) },
          {
            id: 'tracking',
            label: t('courier.buyer.tracking'),
            value: parcel.trackingNumber ? (
              parcel.trackingUrl ? (
                <a
                  href={parcel.trackingUrl}
                  target='_blank'
                  rel='noreferrer noopener'
                  className='inline-flex items-center gap-1 text-primary hover:underline'
                  data-testid='buyer-parcel-tracking'
                >
                  {parcel.trackingNumber}
                  <ExternalLink className='size-3.5' aria-hidden />
                  <span className='sr-only'>{t('courier.buyer.openTracking')}</span>
                </a>
              ) : (
                <span data-testid='buyer-parcel-tracking'>{parcel.trackingNumber}</span>
              )
            ) : (
              t('courier.buyer.trackingPending')
            ),
            mono: true,
          },
          ...(parcel.deliveredAt ? [{ id: 'delivered', label: t('courier.buyer.deliveredAt'), value: formatDateTime(parcel.deliveredAt) }] : []),
        ]}
      />
      <CourierTimeline entries={parcel.timeline} testId='buyer-parcel-timeline' />
    </div>
  );
}

/**
 * "Przesyłka kurierska" on the buyer's order: the parcels the seller sent by courier (status, tracking number, history;
 * no receiver data, no label). Nothing is rendered while there is no parcel, so an order of the platform fleet looks as before.
 */
export function BuyerParcelsPanel({ orderId, className }: { orderId: string; className?: string }) {
  const { t } = useTranslation();
  const query = useOrderParcelsQuery(orderId);
  const parcels = query.data ?? [];
  if (parcels.length === 0) return null;
  return (
    <Section title={t('courier.buyer.title')} className={className} data-testid='buyer-parcels'>
      <div className='flex flex-col gap-6'>
        {parcels.map(p => (
          <ParcelCard key={p.id} parcel={p} />
        ))}
      </div>
    </Section>
  );
}
