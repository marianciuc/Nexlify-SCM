import { zodResolver } from '@hookform/resolvers/zod';
import * as React from 'react';
import { Controller, useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { useSaveVehicleTypeMutation, type VehicleTypeSpec } from '@/api/logistics';
import { FormFieldNumber, FormFieldSelect } from '@/components/forms/common';
import { FormField } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { SwitchField } from '@/components/forms/SwitchField';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Form } from '@/components/ui/form';

const makeSchema = (positive: string) =>
  z.object({
    payloadKg: z.number({ message: positive }).positive(positive),
    pallets: z.number({ message: positive }).int().positive(positive),
    ldm: z.number({ message: positive }).positive(positive),
    profile: z.enum(['car', 'truck']),
    ratePerKm: z.number({ message: positive }).positive(positive),
    ratePerHour: z.number({ message: positive }).positive(positive),
    co2PerKm: z.number({ message: positive }).positive(positive),
    sealRequired: z.boolean(),
  });
type Values = z.infer<ReturnType<typeof makeSchema>>;

export interface VehicleTypeDialogProps {
  type: VehicleTypeSpec | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/** DLG-407 Typ pojazdu: every optimiser parameter of the type (82); "Zapisano typ" (84 DLG-407.01). */
export function VehicleTypeDialog({ type, open, onOpenChange }: VehicleTypeDialogProps) {
  const { t } = useTranslation();
  const save = useSaveVehicleTypeMutation();
  const [error, setError] = React.useState<OperationError | null>(null);
  const schema = React.useMemo(() => makeSchema(t('logistics.vehicleTypeDialog.positive')), [t]);
  const form = useForm<Values>({ resolver: zodResolver(schema) });

  React.useEffect(() => {
    if (open && type) {
      setError(null);
      form.reset({
        payloadKg: type.payloadKg,
        pallets: type.pallets,
        ldm: type.ldm,
        profile: type.profile,
        ratePerKm: type.ratePerKm,
        ratePerHour: type.ratePerHour,
        co2PerKm: type.co2PerKm,
        sealRequired: type.sealRequired,
      });
    }
  }, [open, type, form]);

  const submit = form.handleSubmit(async values => {
    if (!type) return;
    setError(null);
    try {
      await save.mutateAsync({ ...type, ...values });
      onOpenChange(false);
      toast.success(t('logistics.vehicleTypeDialog.toast'));
    } catch {
      setError({ title: t('dialog.operationError') });
    }
  });

  const stepper = (name: 'payloadKg' | 'pallets' | 'ldm', label: string, step: number, unit?: string) => (
    <FormField
      control={form.control}
      name={name}
      label={label}
      hint={unit}
      render={({ field }) => (
        <NumberStepper
          value={field.value}
          onValueChange={field.onChange}
          min={0}
          step={step}
          unit={unit ?? ''}
          hint={null}
        />
      )}
    />
  );

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('logistics.vehicleTypeDialog.title', { type: type?.label ?? '' })}
      description={t('logistics.vehicleTypeDialog.description')}
      submitLabel={t('logistics.vehicleTypeDialog.submit')}
      onSubmit={() => void submit()}
      submitting={save.isPending}
      error={error}
    >
      <Form {...form}>
        <div className='grid gap-4 sm:grid-cols-2'>
          {stepper('payloadKg', t('logistics.vehicleTypeDialog.payload'), 100, 'kg')}
          {stepper('pallets', t('logistics.vehicleTypeDialog.pallets'), 1)}
          {stepper('ldm', t('logistics.vehicleTypeDialog.ldm'), 0.1, 'm')}
          <FormFieldSelect
            control={form.control}
            name='profile'
            label={t('logistics.vehicleTypeDialog.profile')}
            options={[
              { value: 'car', label: 'car' },
              { value: 'truck', label: 'truck' },
            ]}
          />
          <FormFieldNumber
            control={form.control}
            name='ratePerKm'
            label={t('logistics.vehicleTypeDialog.ratePerKm')}
            suffix='zł'
            step='0.01'
          />
          <FormFieldNumber
            control={form.control}
            name='ratePerHour'
            label={t('logistics.vehicleTypeDialog.ratePerHour')}
            suffix='zł'
            step='0.01'
          />
          <FormFieldNumber
            control={form.control}
            name='co2PerKm'
            label={t('logistics.vehicleTypeDialog.co2')}
            suffix='kg'
            step='0.01'
          />
          <Controller
            control={form.control}
            name='sealRequired'
            render={({ field }) => (
              <SwitchField
                className='self-end'
                label={t('logistics.vehicleTypeDialog.seal')}
                checked={field.value}
                onCheckedChange={field.onChange}
              />
            )}
          />
        </div>
      </Form>
    </FormDialog>
  );
}
