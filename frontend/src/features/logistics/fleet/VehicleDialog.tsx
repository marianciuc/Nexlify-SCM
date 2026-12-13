import { zodResolver } from '@hookform/resolvers/zod';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/http';
import {
  useDepotsQuery,
  useSaveVehicleMutation,
  useVehicleTypesQuery,
  type FleetVehicle,
  type VehicleTypeCode,
} from '@/api/logistics';
import { FormFieldInput, FormFieldSelect } from '@/components/forms/common';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Form } from '@/components/ui/form';

import { useIsPartnerWorkspace } from '../shared/base';

const PLATE = /^[A-Za-z]{1,3}\s?[0-9A-Za-z]{3,5}$/;

const makeSchema = (t: (key: string) => string) =>
  z.object({
    plate: z
      .string()
      .trim()
      .min(1, t('logistics.vehicleDialog.plateRequired'))
      .regex(PLATE, t('logistics.vehicleDialog.plateInvalid')),
    typeCode: z.string().min(1, t('logistics.vehicleDialog.typeRequired')),
    depot: z.string().min(1, t('logistics.vehicleDialog.depotRequired')),
  });
type Values = z.infer<ReturnType<typeof makeSchema>>;

export interface VehicleDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Edit mode (SCR-409.01); omitted = new vehicle (SCR-408.01). */
  vehicle?: FleetVehicle | null;
  onSaved?: (vehicle: FleetVehicle) => void;
}

/** DLG-406 Pojazd: plate, type from the catalogue, depot (82); "Zapisano pojazd" (84 DLG-406.01). */
export function VehicleDialog({ open, onOpenChange, vehicle, onSaved }: VehicleDialogProps) {
  const { t } = useTranslation();
  const partner = useIsPartnerWorkspace();
  const save = useSaveVehicleMutation();
  const types = useVehicleTypesQuery();
  const depots = useDepotsQuery();
  const [error, setError] = React.useState<OperationError | null>(null);
  const schema = React.useMemo(() => makeSchema(t), [t]);
  const defaults = React.useMemo<Values>(
    () => ({ plate: vehicle?.plate ?? '', typeCode: vehicle?.typeCode ?? '', depot: vehicle?.depot ?? '' }),
    [vehicle]
  );
  const form = useForm<Values>({ resolver: zodResolver(schema), defaultValues: defaults });

  React.useEffect(() => {
    if (open) {
      setError(null);
      form.reset(defaults);
    }
  }, [open, form, defaults]);

  const submit = form.handleSubmit(async values => {
    setError(null);
    try {
      const saved = await save.mutateAsync({
        id: vehicle?.id,
        plate: values.plate,
        typeCode: values.typeCode as VehicleTypeCode,
        depot: values.depot,
      });
      onOpenChange(false);
      toast.success(t('logistics.vehicleDialog.toast'));
      onSaved?.(saved);
    } catch (e) {
      if (isApiError(e) && e.code === 'PLATE_TAKEN') {
        form.setError('plate', { message: t('logistics.vehicleDialog.plateTaken', { plate: e.detail }) });
        setError({
          title: t('logistics.vehicleDialog.plateTaken', { plate: e.detail }),
          description: t('logistics.vehicleDialog.plateTakenBody'),
        });
      } else if (isApiError(e) && e.code === 'INVALID_PLATE') {
        form.setError('plate', { message: t('logistics.vehicleDialog.plateInvalid') });
      } else {
        setError({ title: t('dialog.operationError') });
      }
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={vehicle ? t('logistics.vehicleDialog.titleEdit', { plate: vehicle.plate }) : t('logistics.vehicleDialog.title')}
      description={
        vehicle
          ? t('logistics.vehicleDialog.descriptionEdit')
          : t(partner ? 'logistics.vehicleDialog.descriptionPartner' : 'logistics.vehicleDialog.description')
      }
      submitLabel={t('logistics.vehicleDialog.submit')}
      onSubmit={() => void submit()}
      submitting={save.isPending}
      error={error}
    >
      <Form {...form}>
        <FormFieldInput
          control={form.control}
          name='plate'
          required
          label={t('logistics.vehicleDialog.plate')}
          placeholder={t('logistics.vehicleDialog.platePlaceholder')}
          autoComplete='off'
          className='uppercase'
        />
        <FormFieldSelect
          control={form.control}
          name='typeCode'
          required
          label={t('logistics.vehicleDialog.type')}
          placeholder={t('logistics.vehicleDialog.typePlaceholder')}
          options={(types.data ?? []).map(type => ({ value: type.code, label: type.label }))}
          className='sm:w-60'
        />
        <FormFieldSelect
          control={form.control}
          name='depot'
          required
          label={t('logistics.vehicleDialog.depot')}
          placeholder={t('logistics.vehicleDialog.depotPlaceholder')}
          options={(depots.data ?? []).map(d => ({ value: d.code, label: d.name }))}
          className='sm:w-60'
        />
      </Form>
    </FormDialog>
  );
}
