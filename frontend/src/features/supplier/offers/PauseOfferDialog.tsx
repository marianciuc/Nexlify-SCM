import { Archive, Info, Pause, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useChangeOfferStatusMutation, type SellerOffer } from '@/api/catalog';
import { InfoNote } from '@/components/feedback/Notice';
import { Field } from '@/components/forms/FormField';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';


/** DLG-203 Wstrzymaj lub archiwizuj ofertę (84 DLG-203.01 Wstrzymaj, .02 Archiwizuj, .03 Anuluj). */
export function PauseOfferDialog({ offer, open, onOpenChange }: { offer: SellerOffer | null; open: boolean; onOpenChange: (open: boolean) => void }) {
  const { t } = useTranslation();
  const change = useChangeOfferStatusMutation();
  const [action, setAction] = React.useState<'pause' | 'archive'>('pause');

  React.useEffect(() => {
    if (open) setAction('pause');
  }, [open]);

  const reservations = offer?.reservations;
  return (
    <FormDialog
      open={open && Boolean(offer)}
      onOpenChange={onOpenChange}
      title={t('supplier.sales.pause.title')}
      description={offer?.productName}
      submitLabel={
        action === 'pause' ? (
          <>
            <Pause aria-hidden />
            {t('supplier.sales.pause.pause')}
          </>
        ) : (
          <>
            <Archive aria-hidden />
            {t('supplier.sales.pause.archive')}
          </>
        )
      }
      destructive={action === 'archive'}
      submitting={change.isPending}
      error={change.error ? { title: t('supplier.sales.common.errorTitle'), description: t('supplier.sales.errors.generic') } : null}
      onSubmit={(event) => {
        event.preventDefault();
        if (!offer) return;
        change.mutate(
          { offerId: offer.id, action },
          {
            onSuccess: () => {
              toast.success(t(action === 'pause' ? 'supplier.sales.pause.paused' : 'supplier.sales.pause.archived'));
              onOpenChange(false);
            },
          },
        );
      }}
    >
      <Field label={t('supplier.sales.pause.action')}>
        <RadioCardGroup value={action} onValueChange={(value) => setAction(value as 'pause' | 'archive')} className='grid-cols-1'>
          <RadioCard value='pause' icon={Truck} title={t('supplier.sales.pause.pause')} description={t('supplier.sales.pause.pauseText')} />
          <RadioCard value='archive' icon={Truck} title={t('supplier.sales.pause.archive')} description={t('supplier.sales.pause.archiveText')} />
        </RadioCardGroup>
      </Field>
      <InfoNote icon={Info}>
        {reservations && reservations.orders > 0
          ? t('supplier.sales.pause.reservations', { orders: reservations.orders, quantity: reservations.quantity })
          : t('supplier.sales.pause.noReservations')}
      </InfoNote>
    </FormDialog>
  );
}
