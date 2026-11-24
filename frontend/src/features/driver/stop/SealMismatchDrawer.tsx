import { Lock, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSealMismatchMutation, type DriverStop } from '@/api/driver';
import { PhotoCapture } from '@/components/domain/driver';
import { Field } from '@/components/forms/FormField';
import { MobileDrawer } from '@/components/overlays';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Input } from '@/components/ui/input';

import { CommentField } from '../components/CommentField';
import { DrawerActions } from '../components/DrawerActions';
import { usePhotoList } from '../hooks';
import { driverToast } from '../toast';

export interface SealMismatchDrawerProps {
  stop: DriverStop;
  expected: string;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onReported: () => void;
}

/** DLG-505 Plomba się nie zgadza (Figma 107:1433): number found, comment, photos; dispatcher notified. */
export function SealMismatchDrawer({
  stop,
  expected,
  open,
  onOpenChange,
  onReported,
}: SealMismatchDrawerProps) {
  const { t } = useTranslation();
  const report = useSealMismatchMutation();
  const photos = usePhotoList();
  const formId = React.useId();
  const [number, setNumber] = React.useState('');
  const [comment, setComment] = React.useState('');
  const [submitted, setSubmitted] = React.useState(false);
  const resetPhotos = photos.reset;

  React.useEffect(() => {
    if (open) {
      setNumber('');
      setComment('');
      setSubmitted(false);
      resetPhotos();
    }
  }, [open, resetPhotos]);

  const numberError = submitted && !number.trim() ? t('driver.mismatch.numberError') : undefined;
  const photoError =
    submitted && photos.photos.length < 1 ? t('driver.common.photosRequired') : undefined;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitted(true);
    if (!number.trim() || photos.photos.length < 1) return;
    report.mutate(
      { stopId: stop.id, number, comment, photos: photos.photos.length },
      {
        onSuccess: () => {
          driverToast.success(t('driver.mismatch.done'));
          onReported();
        },
      }
    );
  };

  return (
    <MobileDrawer
      open={open}
      onOpenChange={onOpenChange}
      title={t('driver.mismatch.title')}
      description={t('driver.mismatch.description', { name: stop.name, number: expected })}
      footer={
        <DrawerActions
          formId={formId}
          submitLabel={t('driver.mismatch.submit')}
          submitIcon={TriangleAlert}
          destructive
          onCancel={() => onOpenChange(false)}
          pending={report.isPending}
        />
      }
    >
      <form id={formId} onSubmit={submit} noValidate className='flex flex-col gap-5 pt-2'>
        <Field label={t('driver.mismatch.number')} required error={numberError}>
          <Input
            size='lg'
            prefix={<Lock aria-hidden className='size-5' />}
            value={number}
            autoComplete='off'
            onChange={e => setNumber(e.target.value.toUpperCase())}
            className='text-base'
          />
        </Field>
        <CommentField value={comment} onChange={setComment} />
        <PhotoCapture
          photos={photos.photos}
          onAdd={photos.add}
          onRemove={photos.remove}
          min={1}
          error={photoError}
        />
        <Alert tone='neutral'>
          <TriangleAlert aria-hidden />
          <AlertDescription>{t('driver.mismatch.note')}</AlertDescription>
        </Alert>
      </form>
    </MobileDrawer>
  );
}
