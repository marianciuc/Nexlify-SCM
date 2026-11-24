import { PackageX, RotateCcw, Truck } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useFailedDeliveryMutation, type DriverFailureReason, type DriverStop } from '@/api/driver';
import { PhotoCapture } from '@/components/domain/driver';
import { RadioCard, RadioCardGroup } from '@/components/forms/RadioCard';
import { MobileDrawer } from '@/components/overlays';
import { Alert, AlertDescription } from '@/components/ui/alert';

import { CommentField } from '../components/CommentField';
import { DrawerActions } from '../components/DrawerActions';
import { usePhotoList } from '../hooks';
import { driverToast } from '../toast';

const REASONS: DriverFailureReason[] = ['NO_RECIPIENT', 'REFUSED', 'WRONG_ADDRESS'];

export interface FailedDeliveryDrawerProps {
  stop: DriverStop;
  depot: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onReported: () => void;
}

/** DLG-506 Nie można doręczyć (Figma 95:5957): reason, comment, photos → stop failed (84 DLG-506.01 → SCR-501). */
export function FailedDeliveryDrawer({
  stop,
  depot,
  open,
  onOpenChange,
  onReported,
}: FailedDeliveryDrawerProps) {
  const { t } = useTranslation();
  const report = useFailedDeliveryMutation();
  const photos = usePhotoList();
  const formId = React.useId();
  const [reason, setReason] = React.useState<DriverFailureReason>('NO_RECIPIENT');
  const [comment, setComment] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  const resetPhotos = photos.reset;

  React.useEffect(() => {
    if (open) {
      setReason('NO_RECIPIENT');
      setComment('');
      setSubmitted(false);
      resetPhotos();
    }
  }, [open, resetPhotos]);

  const photoError =
    submitted && photos.photos.length < 1 ? t('driver.common.photosRequired') : undefined;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitted(true);
    if (photos.photos.length < 1) return;
    report.mutate(
      { stopId: stop.id, reason, comment, photos: photos.photos.length },
      {
        onSuccess: () => {
          driverToast.success(t('driver.failed.done', { n: stop.sequence }));
          onReported();
        },
      }
    );
  };

  return (
    <MobileDrawer
      open={open}
      onOpenChange={onOpenChange}
      title={t('driver.failed.title')}
      description={t('driver.failed.description', {
        n: stop.sequence,
        name: stop.name,
        address: stop.address,
      })}
      footer={
        <DrawerActions
          formId={formId}
          submitLabel={t('driver.failed.submit')}
          submitIcon={PackageX}
          destructive
          onCancel={() => onOpenChange(false)}
          pending={report.isPending}
        />
      }
    >
      <form id={formId} onSubmit={submit} noValidate className='flex flex-col gap-5 pt-2'>
        <fieldset className='flex flex-col gap-2'>
          <legend className='type-body-strong mb-2 text-foreground'>
            {t('driver.common.reason')}
          </legend>
          <RadioCardGroup
            value={reason}
            onValueChange={v => setReason(v as DriverFailureReason)}
            className='gap-2'
          >
            {REASONS.map(r => (
              <RadioCard
                key={r}
                value={r}
                icon={Truck}
                title={t(`driver.failed.reasons.${r}.title`)}
                description={t(`driver.failed.reasons.${r}.description`)}
              />
            ))}
          </RadioCardGroup>
        </fieldset>
        <CommentField value={comment} onChange={setComment} />
        <PhotoCapture
          photos={photos.photos}
          onAdd={photos.add}
          onRemove={photos.remove}
          min={1}
          error={photoError}
        />
        <Alert tone='neutral'>
          <RotateCcw aria-hidden />
          <AlertDescription>{t('driver.failed.note', { depot })}</AlertDescription>
        </Alert>
      </form>
    </MobileDrawer>
  );
}
