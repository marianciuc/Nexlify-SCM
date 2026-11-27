import { Download, ImageIcon, TriangleAlert } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { fixturesEnabled } from '@/api/fixtures-mode';
import type { PurchaseOrder } from '@/api/orders/purchase-types';
import { KeyValueList } from '@/components/layout/KeyValueList';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { formatDateTime } from '@/lib/format';

export interface PodDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  order: PurchaseOrder;
}

/** DLG-107 Potwierdzenie doręczenia (PoD): signature, recipient, photos, shortages, time, GPS, seal (read only). */
export function PodDialog({ open, onOpenChange, order }: PodDialogProps) {
  const { t } = useTranslation();
  const pod = order.pod;
  if (!pod) return null;
  // No PoD file / photo store behind the API yet (logistic keeps the PoD as data on the shipment): in live mode the
  // dialog is read-only — no download action, photos are counted but not openable.
  const demo = fixturesEnabled();
  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('buyer.podDialog.title')}
      description={`${order.shipment?.number ?? ''} · ${order.number} · ${t('buyer.podDialog.trip', { trip: order.shipment?.trip ?? '' })}`}
      cancelLabel={t('dialog.close')}
      submitLabel={
        demo ? (
          <>
            <Download aria-hidden />
            {t('buyer.podDialog.download')}
          </>
        ) : undefined
      }
      onSubmit={demo ? () => toast.info(t('buyer.podDialog.downloading'), { duration: 3000 }) : undefined}
    >
      <div className='grid gap-6 sm:grid-cols-2'>
        <div className='flex flex-col gap-3'>
          <p className='type-body-strong'>{t('buyer.podDialog.signature')}</p>
          <figure className='flex flex-col gap-2 rounded-lg border border-border bg-card p-4'>
            <svg viewBox='0 0 320 100' role='img' aria-label={t('buyer.podDialog.signatureAlt', { name: pod.signatureName })} className='h-28 w-full text-foreground'>
              <path d={pod.signaturePath} fill='none' stroke='currentColor' strokeWidth='3' strokeLinecap='round' strokeLinejoin='round' />
            </svg>
            <div className='flex items-center gap-2 border-t border-border pt-1 text-muted-foreground'>
              <span aria-hidden>×</span>
              <figcaption className='type-body text-foreground'>{pod.signatureName}</figcaption>
            </div>
          </figure>
          <KeyValueList
            items={[
              { id: 'by', label: t('buyer.podDialog.receivedBy'), value: pod.receivedBy },
              { id: 'at', label: t('buyer.podDialog.time'), value: formatDateTime(pod.at) },
              { id: 'gps', label: 'GPS', value: pod.gps },
              { id: 'seal', label: t('buyer.podDialog.seal'), value: pod.seal },
              { id: 'hu', label: t('buyer.podDialog.units'), value: pod.handlingUnits },
            ]}
          />
        </div>
        <div className='flex flex-col gap-3'>
          <p className='type-body-strong'>{t('buyer.podDialog.photos', { count: pod.photos })}</p>
          <ul className='flex flex-wrap gap-3'>
            {Array.from({ length: pod.photos }, (_, i) => (
              <li key={i}>
                {demo ? (
                  <button
                    type='button'
                    className='flex size-20 items-center justify-center rounded-md bg-muted text-muted-foreground outline-none focus-visible:ring-2 focus-visible:ring-ring'
                    aria-label={t('buyer.podDialog.photo', { n: i + 1 })}
                    onClick={() => toast.info(t('buyer.podDialog.photo', { n: i + 1 }))}
                  >
                    <ImageIcon aria-hidden className='size-5' />
                  </button>
                ) : (
                  <span
                    role='img'
                    className='flex size-20 items-center justify-center rounded-md bg-muted text-muted-foreground'
                    aria-label={t('buyer.podDialog.photo', { n: i + 1 })}
                  >
                    <ImageIcon aria-hidden className='size-5' />
                  </span>
                )}
              </li>
            ))}
          </ul>
          {pod.shortage ? (
            <Alert tone='warning' layout='inline'>
              <TriangleAlert aria-hidden />
              <AlertTitle className='line-clamp-none'>{t('buyer.podDialog.shortage')}</AlertTitle>
              <AlertDescription>{pod.shortage}</AlertDescription>
            </Alert>
          ) : null}
        </div>
      </div>
    </FormDialog>
  );
}
