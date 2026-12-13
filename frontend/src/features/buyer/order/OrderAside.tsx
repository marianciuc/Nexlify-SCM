import { FileText, Map as MapIcon } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import type { PurchaseOrder } from '@/api/orders/purchase-types';
import { deliveryCarrierLabel, tripDriverLabel } from '@/components/domain/orders/delivery-carrier';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { Section } from '@/components/layout/Section';
import { Button } from '@/components/ui/button';
import { formatDateTime, formatMoney, formatNip } from '@/lib/format';

import { orderWindowLabel } from '../checkout/PlacedScreen';
import { TotalsList } from '../shared/TotalsList';

export interface OrderAsideProps {
  order: PurchaseOrder;
  onTrack: () => void;
  /** SCR-108.05 → DLG-010 PDF viewer. */
  onTransportDoc: () => void;
}

/** SCR-108 side column: Podsumowanie, Dostawa (SCR-108.03 / .05), Sprzedawca. */
export function OrderAside({ order, onTrack, onTransportDoc }: OrderAsideProps) {
  const { t } = useTranslation();
  const paid = Number(order.paidGross) > 0;
  return (
    <>
      <Section title={t('buyer.totals.summary')}>
        <TotalsList
          rows={[
            { id: 'goods', label: t('buyer.totals.goodsNet'), value: formatMoney(order.goodsNet) },
            { id: 'delivery', label: t('buyer.order.deliveryNet'), value: formatMoney(order.deliveryNet) },
            { id: 'vat', label: t('buyer.totals.vat'), value: formatMoney(order.vat) },
          ]}
          totals={[
            { id: 'gross', label: t('buyer.totals.gross'), value: formatMoney(order.totalGross) },
            {
              id: 'paid',
              label: t('buyer.order.paid'),
              value: <span className={paid ? 'text-status-success-fg' : undefined}>{formatMoney(order.paidGross)}</span>,
            },
          ]}
        />
      </Section>
      <Section title={t('buyer.order.delivery')}>
        <div className='flex flex-col gap-3'>
          <KeyValueList
            items={[
              { id: 'carrier', label: t('common.deliveryCarrier.label'), value: deliveryCarrierLabel(t, order.delivery) },
              ...(order.shipment
                ? [
                    { id: 'shipment', label: t('buyer.order.shipment'), value: order.shipment.number, mono: true },
                    { id: 'trip', label: t('buyer.order.trip'), value: tripDriverLabel(order.shipment.trip, order.shipment.driver) },
                    ...(order.shipment.deliveredAt
                      ? [
                          { id: 'delivered', label: t('buyer.order.deliveredAt'), value: formatDateTime(order.shipment.deliveredAt) },
                          { id: 'by', label: t('buyer.order.receivedBy'), value: order.shipment.receivedBy },
                        ]
                      : []),
                  ]
                : [
                    { id: 'window', label: t('buyer.order.window'), value: orderWindowLabel(order) },
                    { id: 'address', label: t('buyer.order.address'), value: `${order.location.name}, ${order.location.address}` },
                  ]),
            ]}
          />
          {order.shipment ? (
            <div className='flex flex-wrap gap-2'>
              <Button variant='outline' size='sm' onClick={onTrack}>
                <MapIcon aria-hidden />
                {t('buyer.order.track')}
              </Button>
              <Button variant='ghost' size='sm' onClick={onTransportDoc}>
                <FileText aria-hidden />
                {t('buyer.order.transportDoc')}
              </Button>
            </div>
          ) : null}
        </div>
      </Section>
      <Section title={t('buyer.order.seller')}>
        <KeyValueList
          items={[
            { id: 'name', label: t('buyer.order.company'), value: order.seller.name },
            { id: 'nip', label: 'NIP', value: formatNip(order.seller.nip), mono: true },
            { id: 'score', label: t('buyer.order.reliability'), value: `${order.seller.score} / 100` },
          ]}
        />
      </Section>
    </>
  );
}
