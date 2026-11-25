import { Check, MapPin, MapPinOff } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import { useSaveSellerWarehouseMutation, type SellerWarehouse } from '@/api/warehouse/warehouses';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { formatNumber } from '@/lib/format';

import { useWarehouseError } from '../shared/errors';

export interface WarehouseDialogProps {
  /** `null` = new warehouse. */
  warehouse: SellerWarehouse | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

interface FormState {
  code: string;
  name: string;
  address: string;
  docks: number;
  hours: string;
  zones: string;
  lat: string;
  lng: string;
}

const EMPTY: FormState = {
  code: '',
  name: '',
  address: '',
  docks: 1,
  hours: '',
  zones: '',
  lat: '',
  lng: '',
};

const toNumber = (value: string) => Number(value.replace(',', '.'));
const validCoord = (value: string, limit: number) =>
  value.trim() !== '' && Number.isFinite(toNumber(value)) && Math.abs(toNumber(value)) <= limit;
const coord = (value: number) => formatNumber(value, { maximumFractionDigits: 4 });

/** DLG-301 Magazyn (84 DLG-301.01 Zapisz → toast, .02 Popraw pinezkę, .03 Anuluj; X1 GEO_MISSING). */
export function WarehouseDialog({ warehouse, open, onOpenChange }: WarehouseDialogProps) {
  const { t } = useTranslation();
  const mutation = useSaveSellerWarehouseMutation();
  const toError = useWarehouseError();
  const [form, setForm] = React.useState<FormState>(EMPTY);
  const [pinMode, setPinMode] = React.useState(false);
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    setForm(
      warehouse
        ? {
            code: warehouse.code,
            name: warehouse.name,
            address: warehouse.address,
            docks: warehouse.docks,
            hours: warehouse.hours,
            zones: warehouse.zones,
            lat: warehouse.lat === null ? '' : String(warehouse.lat),
            lng: warehouse.lng === null ? '' : String(warehouse.lng),
          }
        : EMPTY
    );
    setPinMode(false);
    setSubmitted(false);
    mutation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, warehouse?.id]);

  const set = <K extends keyof FormState>(key: K, value: FormState[K]) =>
    setForm(prev => ({ ...prev, [key]: value }));

  const codeValid = /^[A-Z0-9]{2,6}$/.test(form.code.trim().toUpperCase());
  const pinValid = validCoord(form.lat, 90) && validCoord(form.lng, 180);
  const required = (value: string) =>
    submitted && value.trim() === '' ? t('warehouse.warehouses.dialog.required') : undefined;

  const geoMissing = isApiError(mutation.error) && mutation.error.code === 'GEO_MISSING';
  const codeTaken = isApiError(mutation.error) && mutation.error.code === 'WAREHOUSE_CODE_TAKEN';
  const error = geoMissing
    ? {
        title: t('warehouse.warehouses.dialog.geoMissing.title'),
        description: t('warehouse.warehouses.dialog.geoMissing.description'),
      }
    : codeTaken
      ? { title: t('warehouse.warehouses.dialog.codeTaken', { code: form.code.toUpperCase() }) }
      : toError(mutation.error);

  const submit = () => {
    setSubmitted(true);
    if (!codeValid || form.name.trim() === '' || form.address.trim() === '') return;
    if (pinMode && !pinValid) return;
    mutation.mutate(
      {
        id: warehouse?.id,
        code: form.code,
        name: form.name,
        address: form.address,
        docks: form.docks,
        hours: form.hours,
        zones: form.zones,
        pin: pinMode ? { lat: toNumber(form.lat), lng: toNumber(form.lng) } : null,
      },
      {
        onSuccess: () => {
          toast.success(t('warehouse.warehouses.dialog.saved'));
          onOpenChange(false);
        },
      }
    );
  };

  const hasPoint = pinMode ? pinValid : warehouse !== null && warehouse.lat !== null && !geoMissing;
  const pointText = pinMode
    ? pinValid
      ? `${coord(toNumber(form.lat))}, ${coord(toNumber(form.lng))}`
      : null
    : warehouse?.lat !== null && warehouse?.lat !== undefined && warehouse.lng !== null
      ? `${coord(warehouse.lat)}, ${coord(warehouse.lng)}`
      : null;

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      size='lg'
      title={t('warehouse.warehouses.dialog.title')}
      description={
        warehouse
          ? `${warehouse.code} · ${warehouse.name}`
          : t('warehouse.warehouses.dialog.newDescription')
      }
      submitLabel={
        <>
          <Check aria-hidden />
          {t('warehouse.warehouses.dialog.save')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={error}
    >
      <div className='grid gap-6 md:grid-cols-[minmax(0,1fr)_300px]'>
        <div className='grid content-start gap-4 sm:grid-cols-2'>
          <Field
            label={t('warehouse.warehouses.dialog.code')}
            required
            hint={t('warehouse.warehouses.dialog.codeHint')}
            error={
              submitted && !codeValid ? t('warehouse.warehouses.dialog.codeInvalid') : undefined
            }
          >
            <Input
              value={form.code}
              onChange={e => set('code', e.target.value.toUpperCase())}
              readOnly={warehouse !== null}
              maxLength={6}
              className='font-mono'
            />
          </Field>
          <Field label={t('warehouse.warehouses.dialog.name')} required error={required(form.name)}>
            <Input value={form.name} onChange={e => set('name', e.target.value)} />
          </Field>
          <Field
            label={t('warehouse.warehouses.dialog.address')}
            required
            error={required(form.address)}
          >
            <Input
              value={form.address}
              onChange={e => set('address', e.target.value)}
              placeholder={t('warehouse.warehouses.dialog.addressPlaceholder')}
            />
          </Field>
          <Field label={t('warehouse.warehouses.dialog.docks')}>
            <NumberStepper
              value={form.docks}
              onValueChange={v => set('docks', v)}
              min={0}
              max={40}
              hint={null}
              aria-label={t('warehouse.warehouses.dialog.docks')}
            />
          </Field>
          <Field label={t('warehouse.warehouses.dialog.hours')}>
            <Input
              value={form.hours}
              onChange={e => set('hours', e.target.value)}
              placeholder='pn–pt 07:00–15:00'
            />
          </Field>
          <Field label={t('warehouse.warehouses.dialog.zones')}>
            <Input
              value={form.zones}
              onChange={e => set('zones', e.target.value)}
              placeholder={t('warehouse.warehouses.dialog.zonesPlaceholder')}
            />
          </Field>
        </div>

        <div className='flex flex-col gap-3'>
          <div
            data-slot='warehouse-pin'
            data-state={hasPoint ? 'set' : 'missing'}
            className='flex min-h-40 flex-1 flex-col items-center justify-center gap-2 rounded-lg border border-border bg-muted p-4 text-center'
          >
            {hasPoint ? (
              <MapPin aria-hidden className='size-7 text-destructive' />
            ) : (
              <MapPinOff aria-hidden className='size-7 text-muted-foreground' />
            )}
            <p className='type-body-strong text-foreground'>
              {hasPoint
                ? t('warehouse.warehouses.dialog.pinSet')
                : t('warehouse.warehouses.dialog.pinMissing')}
            </p>
            <p className='type-mono text-muted-foreground'>
              {pointText ?? t('warehouse.warehouses.dialog.pinAuto')}
            </p>
          </div>
          {pinMode ? (
            <div className='grid grid-cols-2 gap-3'>
              <Field
                label={t('warehouse.warehouses.dialog.lat')}
                error={
                  submitted && !validCoord(form.lat, 90)
                    ? t('warehouse.warehouses.dialog.coordInvalid')
                    : undefined
                }
              >
                <Input
                  value={form.lat}
                  onChange={e => set('lat', e.target.value)}
                  inputMode='decimal'
                  placeholder='52.4421'
                />
              </Field>
              <Field
                label={t('warehouse.warehouses.dialog.lng')}
                error={
                  submitted && !validCoord(form.lng, 180)
                    ? t('warehouse.warehouses.dialog.coordInvalid')
                    : undefined
                }
              >
                <Input
                  value={form.lng}
                  onChange={e => set('lng', e.target.value)}
                  inputMode='decimal'
                  placeholder='16.9423'
                />
              </Field>
            </div>
          ) : (
            <Button
              type='button'
              variant='outline'
              className='self-start'
              onClick={() => setPinMode(true)}
            >
              <MapPin aria-hidden />
              {t('warehouse.warehouses.dialog.fixPin')}
            </Button>
          )}
        </div>
      </div>
    </FormDialog>
  );
}
