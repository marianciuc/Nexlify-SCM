import { Truck } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { SalesOrderDelivery } from '@/api/trade';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { formatDate, formatDateTime } from '@/lib/format';

/** Read-only delivery of a confirmed order: status, shipment, the planned day and window, the delivery time. */
export function DeliveryStatusCard({ delivery }: { delivery: SalesOrderDelivery }) {
  const { t } = useTranslation();
  if (delivery.mode !== 'OWN_FLEET') return null;
  const address = [delivery.street, [delivery.postalCode, delivery.city].filter(Boolean).join(' ')].filter(Boolean).join(', ');
  const eta = delivery.date
    ? `${formatDate(delivery.date)}${delivery.windowFrom && delivery.windowTo ? `, ${delivery.windowFrom}–${delivery.windowTo}` : ''}`
    : null;
  return (
    <Section title={t('trade.delivery.title')}>
      <div data-testid='delivery-status-card'>
        <KeyValueList
          items={[
            {
              id: 'status',
              label: t('trade.delivery.statusLabel'),
              value: (
                <span className='inline-flex items-center gap-1.5'>
                  <Truck className='size-4 text-muted-foreground' aria-hidden />
                  {t(`trade.delivery.status.${delivery.status}`)}
                </span>
              ),
            },
            ...(address ? [{ id: 'address', label: t('trade.delivery.address'), value: address }] : []),
            ...(delivery.shipmentNumber ? [{ id: 'shipment', label: t('trade.delivery.shipment'), value: delivery.shipmentNumber }] : []),
            ...(eta ? [{ id: 'eta', label: t('trade.delivery.eta'), value: eta }] : []),
            ...(delivery.deliveredAt
              ? [{ id: 'deliveredAt', label: t('trade.delivery.deliveredAt'), value: formatDateTime(delivery.deliveredAt) }]
              : []),
            ...(delivery.note ? [{ id: 'note', label: t('trade.delivery.note'), value: delivery.note }] : []),
          ]}
        />
      </div>
    </Section>
  );
}
