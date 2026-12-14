import { Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useAddDamageMutation, type DriverDamageKind, type DriverStop } from '@/api/driver';
import { PhotoCapture } from '@/components/domain/driver';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { MobileDrawer } from '@/components/overlays';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';

import { DrawerActions } from '../components/DrawerActions';
import { usePhotoList } from '../hooks';
import { driverToast } from '../toast';

const KINDS: DriverDamageKind[] = ['DAMAGED_PACKAGING', 'MISSING', 'DAMAGED_GOODS'];

export interface DamageDrawerProps {
  stop: DriverStop;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onAdded: () => void;
}

/** DLG-504 Brak lub uszkodzenie (Figma 91:32288): unit, type, quantity, photos → added to the PoD. */
export function DamageDrawer({ stop, open, onOpenChange, onAdded }: DamageDrawerProps) {
  const { t } = useTranslation();
  const add = useAddDamageMutation();
  const photos = usePhotoList();
  const formId = React.useId();
  const [sscc, setSscc] = React.useState('');
  const [kind, setKind] = React.useState<DriverDamageKind>('DAMAGED_PACKAGING');
  const [quantity, setQuantity] = React.useState<number | undefined>(1);
  const [submitted, setSubmitted] = React.useState(false);
  const resetPhotos = photos.reset;

  React.useEffect(() => {
    if (open) {
      setSscc('');
      setKind('DAMAGED_PACKAGING');
      setQuantity(1);
      setSubmitted(false);
      resetPhotos();
    }
  }, [open, resetPhotos]);

  const unitError = submitted && !sscc ? t('driver.damage.unitError') : undefined;
  const photoError =
    submitted && photos.photos.length < 1 ? t('driver.common.photosRequired') : undefined;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitted(true);
    const unit = stop.units.find(u => u.sscc === sscc);
    if (!unit || !quantity || photos.photos.length < 1) return;
    add.mutate(
      {
        stopId: stop.id,
        damage: { sscc, label: unit.label, kind, quantity, photos: photos.photos.length },
      },
      {
        onSuccess: () => {
          driverToast.success(t('driver.damage.added'));
          onAdded();
        },
      }
    );
  };

  return (
    <MobileDrawer
      open={open}
      onOpenChange={onOpenChange}
      title={t('driver.damage.title')}
      description={t('driver.damage.description', {
        name: stop.name,
        shipment: stop.shipmentNumber ?? '',
      })}
      footer={
        <DrawerActions
          formId={formId}
          submitLabel={t('driver.damage.submit')}
          submitIcon={Plus}
          onCancel={() => onOpenChange(false)}
          pending={add.isPending}
        />
      }
    >
      <form id={formId} onSubmit={submit} noValidate className='flex flex-col gap-5 pt-2'>
        <Field label={t('driver.damage.unit')} required error={unitError}>
          <Select value={sscc} onValueChange={setSscc}>
            <SelectTrigger className='w-full text-base data-[size=default]:h-12'>
              <SelectValue placeholder={t('driver.damage.unitPlaceholder')} />
            </SelectTrigger>
            <SelectContent>
              {stop.units.map(u => (
                <SelectItem key={u.sscc} value={u.sscc} className='min-h-11 text-base'>
                  {u.label} · {u.sscc}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('driver.damage.kind')}>
          <Select value={kind} onValueChange={v => setKind(v as DriverDamageKind)}>
            <SelectTrigger className='w-full text-base data-[size=default]:h-12'>
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {KINDS.map(k => (
                <SelectItem key={k} value={k} className='min-h-11 text-base'>
                  {t(`driver.damage.kinds.${k}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        </Field>
        <Field label={t('driver.damage.quantity')} hint={t('driver.damage.pcs')}>
          <NumberStepper
            size='driver'
            value={quantity}
            onValueChange={setQuantity}
            min={1}
            hint={null}
            className='w-[196px]'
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
