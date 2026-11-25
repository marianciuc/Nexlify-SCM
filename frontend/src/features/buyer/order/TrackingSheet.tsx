import { Check, CircleCheck, Clock, MapPin, Package } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useShipmentTrackingQuery } from '@/api/orders/purchase-queries';
import type { TrackingStop } from '@/api/orders/purchase-types';
import { MapPanel } from '@/components/domain/logistics/MapPanel';
import { Notice } from '@/components/feedback/Notice';
import { DetailSheet } from '@/components/overlays/DetailSheet';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatTime } from '@/lib/format';
import { StateFrame } from '@/patterns/StateFrame';


const STOP_ICON = { pickup: Package, stop: CircleCheck, destination: MapPin } as const;

export interface TrackingSheetProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  orderId: string;
}

/** DRW-101 Śledzenie przesyłki: map + ETA with window, delay, stop timeline; map ↔ table (DRW-101.01). */
export function TrackingSheet({ open, onOpenChange, orderId }: TrackingSheetProps) {
  const { t } = useTranslation();
  const tracking = useShipmentTrackingQuery(orderId, open);
  const data = tracking.data;

  const stopDetail = (stop: TrackingStop) =>
    stop.kind === 'pickup'
      ? t('buyer.tracking.pickedUp', { time: formatTime(stop.time) })
      : stop.done
        ? t('buyer.tracking.delivered', { time: formatTime(stop.time) })
        : t('buyer.tracking.eta', { time: formatTime(stop.time) });

  return (
    <DetailSheet
      open={open}
      onOpenChange={onOpenChange}
      width={400}
      title={t('buyer.tracking.title')}
      description={data ? `${data.shipmentNumber} · ${data.tripNumber} · ${data.vehicle}` : undefined}
      footer={<Button onClick={() => onOpenChange(false)}>{t('dialog.close')}</Button>}
    >
      {tracking.isError ? (
        <StateFrame type='error' size='section' onRetry={() => void tracking.refetch()} />
      ) : !data ? (
        <StateFrame type='loading' size='section' loadingPreset='map' />
      ) : (
        <div className='flex flex-col gap-4'>
          {data.tilesUnavailable ? (
            <Notice align='center' tone='warning' title={t('buyer.tracking.tilesTitle')} description={t('buyer.tracking.tilesDescription')} />
          ) : data.delay ? (
            <Notice align='center'
              tone='warning'
              title={t('buyer.tracking.delayTitle', { from: formatTime(data.delay.newStart), to: formatTime(data.delay.newEnd) })}
              description={t('buyer.tracking.delayDescription', {
                from: formatTime(data.delay.originalStart),
                to: formatTime(data.delay.originalEnd),
                road: data.delay.reason,
              })}
            />
          ) : (
            <Notice align='center' tone='success' title={t('buyer.tracking.onTime', { time: formatTime(data.eta) })} />
          )}
          <MapPanel
            mode={data.tilesUnavailable ? 'tilesUnavailable' : 'single'}
            height={240}
            label={t('buyer.tracking.mapLabel', { number: data.shipmentNumber })}
            delivery={{
              path: data.path,
              vehicle: { ...data.vehiclePosition, name: data.vehicle },
              destination: {
                ...data.path[data.path.length - 1]!,
                name: data.stops[data.stops.length - 1]!.name,
                eta: t('buyer.tracking.etaShort', { time: formatTime(data.eta) }),
                detail: t('buyer.tracking.window', { from: formatTime(data.window.start), to: formatTime(data.window.end) }),
              },
            }}
          />
          <ol className='flex flex-col divide-y divide-border' aria-label={t('buyer.tracking.stops')}>
            {data.stops.map((stop) => {
              const Icon = STOP_ICON[stop.kind];
              return (
                <li key={stop.id} className='flex items-start gap-3 py-3'>
                  <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
                    <Icon aria-hidden className='size-4' />
                  </span>
                  <span className='flex min-w-0 flex-1 flex-col'>
                    <span className='type-body-strong'>{stop.name}</span>
                    <span className='type-caption text-muted-foreground'>{stopDetail(stop)}</span>
                  </span>
                  {stop.delayMinutes ? (
                    <StatusChip tone='warning' icon={Clock} label={t('buyer.tracking.late', { minutes: stop.delayMinutes })} />
                  ) : (
                    <StatusChip tone='success' icon={Check} label='OK' />
                  )}
                </li>
              );
            })}
          </ol>
        </div>
      )}
    </DetailSheet>
  );
}
