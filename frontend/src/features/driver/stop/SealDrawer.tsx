import { Check, Lock } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSaveSealMutation, type DriverStop } from '@/api/driver';
import { PhotoCapture } from '@/components/domain/driver';
import { Field } from '@/components/forms/FormField';
import { MobileDrawer } from '@/components/overlays';
import { Input } from '@/components/ui/input';

import { DrawerActions } from '../components/DrawerActions';
import type { usePhotoList } from '../hooks';
import { driverToast } from '../toast';

export interface SealDrawerProps {
  stop: DriverStop;
  /** Suggested number (planned seal of the trip). */
  suggested: string;
  photos: ReturnType<typeof usePhotoList>;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onSaved: () => void;
}

/** DLG-503 Plomba (Figma 91:32083): seal number + photos (84 DLG-503.01 → toast "Zapisano plombę"). */
export function SealDrawer({
  stop,
  suggested,
  photos,
  open,
  onOpenChange,
  onSaved,
}: SealDrawerProps) {
  const { t } = useTranslation();
  const save = useSaveSealMutation();
  const formId = React.useId();
  const [number, setNumber] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setNumber(stop.seal?.number ?? suggested);
      setSubmitted(false);
    }
  }, [open, stop.seal?.number, suggested]);

  const numberError = submitted && !number.trim() ? t('driver.seal.numberError') : undefined;
  const photoError =
    submitted && photos.photos.length < 1 ? t('driver.common.photosRequired') : undefined;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitted(true);
    if (!number.trim() || photos.photos.length < 1) return;
    save.mutate(
      { stopId: stop.id, number, photos: photos.photos.length },
      {
        onSuccess: () => {
          driverToast.success(t('driver.seal.saved'));
          onSaved();
        },
      }
    );
  };

  return (
    <MobileDrawer
      open={open}
      onOpenChange={onOpenChange}
      title={t('driver.seal.title')}
      description={t('driver.seal.description')}
      footer={
        <DrawerActions
          formId={formId}
          submitLabel={t('driver.seal.save')}
          submitIcon={Check}
          onCancel={() => onOpenChange(false)}
          pending={save.isPending}
        />
      }
    >
      <form id={formId} onSubmit={submit} noValidate className='flex flex-col gap-5 pt-2'>
        <Field label={t('driver.seal.number')} required error={numberError}>
          <Input
            size='lg'
            prefix={<Lock aria-hidden className='size-5' />}
            value={number}
            autoComplete='off'
            autoCapitalize='characters'
            onChange={e => setNumber(e.target.value.toUpperCase())}
            className='text-base'
          />
        </Field>
        <PhotoCapture
          photos={photos.photos}
          onAdd={photos.add}
          onRemove={photos.remove}
          min={1}
          error={photoError}
        />
      </form>
    </MobileDrawer>
  );
}
