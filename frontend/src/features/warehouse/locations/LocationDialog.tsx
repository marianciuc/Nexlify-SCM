import { Check } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isApiError } from '@/api/http';
import {
  LOCATION_CODE,
  ZONE_KINDS,
  useSaveLocationMutation,
  useSaveZoneMutation,
  type LocationView,
  type ZoneKind,
  type ZoneView,
} from '@/api/warehouse/locations';
import { Field } from '@/components/forms/FormField';
import { SwitchField } from '@/components/forms/SwitchField';
import { FormDialog } from '@/components/overlays/FormDialog';
import { toast } from '@/components/overlays/toast';
import { Input } from '@/components/ui/input';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';

import { useWarehouseError } from '../shared/errors';

const NO_ZONE = '__none__';

export interface LocationDialogProps {
  mode: 'zone' | 'location';
  warehouseId: string;
  /** Zones of the warehouse (the location's zone select). */
  zones: ZoneView[];
  /** Row being edited; `null` = new. */
  item: ZoneView | LocationView | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-322 Strefa / lokalizacja: code (unique in the warehouse), zone name and kind, or the zone of a location. */
export function LocationDialog({ mode, warehouseId, zones, item, open, onOpenChange }: LocationDialogProps) {
  const { t } = useTranslation();
  const saveZone = useSaveZoneMutation();
  const saveLocation = useSaveLocationMutation();
  const mutation = mode === 'zone' ? saveZone : saveLocation;
  const toError = useWarehouseError();
  const [code, setCode] = React.useState('');
  const [name, setName] = React.useState('');
  const [kind, setKind] = React.useState<ZoneKind>('STORAGE');
  const [zoneId, setZoneId] = React.useState(NO_ZONE);
  const [active, setActive] = React.useState(true);
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (!open) return;
    const zone = mode === 'zone' ? (item as ZoneView | null) : null;
    const location = mode === 'location' ? (item as LocationView | null) : null;
    setCode(item?.code ?? '');
    setName(zone?.name ?? '');
    setKind(zone?.kind ?? 'STORAGE');
    setZoneId(location?.zoneId ?? NO_ZONE);
    setActive(location?.active ?? true);
    setSubmitted(false);
    saveZone.reset();
    saveLocation.reset();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- reset only when the dialog opens
  }, [open, item?.id, mode]);

  const normalized = code.trim().toUpperCase();
  const isDefault = mode === 'location' && (item as LocationView | null)?.isDefault === true;
  const codeTaken = isApiError(mutation.error) && mutation.error.code === 'LOCATION_CODE_EXISTS';
  const clientError =
    !LOCATION_CODE.test(normalized) ? t('warehouse.locations.dialog.codeInvalid') : undefined;
  const codeError = (submitted ? clientError : undefined) ?? (codeTaken ? t('warehouse.locations.dialog.codeTaken', { code: normalized }) : undefined);
  const nameError = mode === 'zone' && submitted && name.trim() === '' ? t('warehouse.locations.dialog.required') : undefined;

  const done = () => {
    toast.success(t(mode === 'zone' ? 'warehouse.locations.dialog.zoneSaved' : 'warehouse.locations.dialog.locationSaved'));
    onOpenChange(false);
  };
  const submit = () => {
    setSubmitted(true);
    if ((!isDefault && clientError) || (mode === 'zone' && name.trim() === '')) return;
    if (mode === 'zone') {
      saveZone.mutate({ id: item?.id, warehouseId, code: normalized, name: name.trim(), kind }, { onSuccess: done });
    } else {
      saveLocation.mutate(
        { id: item?.id, warehouseId, code: normalized, zoneId: zoneId === NO_ZONE ? null : zoneId, active },
        { onSuccess: done }
      );
    }
  };

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t(`warehouse.locations.dialog.${mode}.${item ? 'titleEdit' : 'titleNew'}`)}
      description={t(`warehouse.locations.dialog.${mode}.description`)}
      submitLabel={
        <>
          <Check aria-hidden />
          {t('warehouse.locations.dialog.save')}
        </>
      }
      onSubmit={submit}
      submitting={mutation.isPending}
      error={codeTaken ? null : toError(mutation.error)}
    >
      <Field
        label={t('warehouse.locations.dialog.code')}
        required
        hint={isDefault ? t('warehouse.locations.dialog.defaultHint') : t('warehouse.locations.dialog.codeHint')}
        error={codeError}
      >
        <Input
          className='font-mono'
          value={code}
          onChange={e => setCode(e.target.value.toUpperCase())}
          readOnly={isDefault}
          maxLength={32}
        />
      </Field>
      {mode === 'zone' ? (
        <>
          <Field label={t('warehouse.locations.dialog.zoneName')} required error={nameError}>
            <Input value={name} onChange={e => setName(e.target.value)} />
          </Field>
          <Field label={t('warehouse.locations.dialog.zoneKind')}>
            <Select value={kind} onValueChange={v => setKind(v as ZoneKind)}>
              <SelectTrigger className='w-full min-w-0' aria-label={t('warehouse.locations.dialog.zoneKind')}>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {ZONE_KINDS.map(k => (
                  <SelectItem key={k} value={k}>
                    {t(`warehouse.locations.kind.${k}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        </>
      ) : (
        <>
          <Field label={t('warehouse.locations.dialog.zoneField')}>
            <Select value={zoneId} onValueChange={setZoneId}>
              <SelectTrigger className='w-full min-w-0' aria-label={t('warehouse.locations.dialog.zoneField')}>
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value={NO_ZONE}>{t('warehouse.locations.dialog.noZone')}</SelectItem>
                {zones.map(z => (
                  <SelectItem key={z.id} value={z.id}>
                    {`${z.code} · ${z.name}`}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
          {item && !isDefault ? (
            <SwitchField
              label={t('warehouse.locations.dialog.active')}
              description={t('warehouse.locations.dialog.activeHint')}
              checked={active}
              onCheckedChange={setActive}
            />
          ) : null}
        </>
      )}
    </FormDialog>
  );
}
