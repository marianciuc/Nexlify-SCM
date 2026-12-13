import { zodResolver } from '@hookform/resolvers/zod';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import {
  PLANNING_TIME_LIMITS,
  useDepotsQuery,
  usePlanningFleetQuery,
  usePlanningParamsQuery,
  useSavePlanningParamsMutation,
  type PlanVehicleType,
} from '@/api/logistics';
import { FormFieldCheckbox, FormFieldSelect } from '@/components/forms/common';
import { SwitchField } from '@/components/forms/SwitchField';
import { FormDialog } from '@/components/overlays';
import { Form } from '@/components/ui/form';

import { depotOptions, depotValue } from './depot-options';

const TYPES: PlanVehicleType[] = ['SEMI', 'TRUCK', 'VAN'];

const schema = z
  .object({
    timeLimit: z.string(),
    depot: z.string().min(1),
    SEMI: z.boolean(),
    TRUCK: z.boolean(),
    VAN: z.boolean(),
    includeBackhauls: z.boolean(),
  })
  .refine(v => v.SEMI || v.TRUCK || v.VAN, {
    path: ['includeBackhauls'],
    message: 'fleetRequired',
  });
type Values = z.infer<typeof schema>;

export interface RunParamsDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  date: string;
  dateLabel: string;
  /** Starts the run after the parameters are saved (DLG-401.01 → SCR-403). */
  onRun: () => Promise<void>;
}

/** DLG-401 Parametry przebiegu: solver time, depots, vehicle types, backhauls (82: PF-06). */
export function RunParamsDialog({
  open,
  onOpenChange,
  date,
  dateLabel,
  onRun,
}: RunParamsDialogProps) {
  const { t } = useTranslation();
  const params = usePlanningParamsQuery();
  const fleet = usePlanningFleetQuery(date);
  // The caller's own depots (scoped by the backend): a partner never sees nor picks a platform depot.
  const depots = useDepotsQuery();
  const save = useSavePlanningParamsMutation();
  const [submitting, setSubmitting] = React.useState(false);

  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: {
      timeLimit: '60',
      depot: '',
      SEMI: true,
      TRUCK: true,
      VAN: true,
      includeBackhauls: true,
    },
  });

  React.useEffect(() => {
    if (!open || !params.data || !depots.data) return;
    const p = params.data;
    form.reset({
      timeLimit: String(p.timeLimitS),
      depot: depotValue(depots.data, p.depot),
      SEMI: p.vehicleTypes.includes('SEMI'),
      TRUCK: p.vehicleTypes.includes('TRUCK'),
      VAN: p.vehicleTypes.includes('VAN'),
      includeBackhauls: p.includeBackhauls,
    });
  }, [open, params.data, depots.data, form]);

  const available = (type: PlanVehicleType) =>
    fleet.data?.vehicles.filter(v => v.type === type && !v.busyTripId).length ?? 0;
  const fleetError = form.formState.errors.includeBackhauls?.message;

  const submit = form.handleSubmit(async values => {
    setSubmitting(true);
    try {
      await save.mutateAsync({
        timeLimitS: Number(values.timeLimit),
        depot: values.depot,
        vehicleTypes: TYPES.filter(type => values[type]),
        includeBackhauls: values.includeBackhauls,
      });
      await onRun();
    } finally {
      setSubmitting(false);
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('logistics.params.title')}
      description={t('logistics.params.description', { date: dateLabel })}
      submitLabel={t('logistics.params.submit')}
      onSubmit={() => void submit()}
      submitting={submitting}
    >
      <Form {...form}>
        <div className='grid gap-4 sm:grid-cols-2'>
          <FormFieldSelect
            control={form.control}
            name='timeLimit'
            label={t('logistics.params.timeLimit')}
            options={PLANNING_TIME_LIMITS.map(s => ({
              value: String(s),
              label: t('logistics.params.timeLimitValue', { value: s }),
            }))}
          />
          <FormFieldSelect
            control={form.control}
            name='depot'
            label={t('logistics.params.depot')}
            options={depotOptions(depots.data ?? [], params.data?.depot)}
          />
        </div>
        <fieldset className='grid gap-3'>
          <legend className='type-body-strong mb-3 text-foreground'>
            {t('logistics.params.fleet')}
          </legend>
          <div className='grid gap-x-4 gap-y-3 sm:grid-cols-2'>
            {TYPES.map(type => (
              <FormFieldCheckbox
                key={type}
                control={form.control}
                name={type}
                label={t('logistics.params.available', {
                  name: t(`logistics.params.vehicle.${type}`),
                  count: available(type),
                })}
              />
            ))}
            <SwitchField
              checked={form.watch('includeBackhauls')}
              onCheckedChange={checked =>
                form.setValue('includeBackhauls', checked, { shouldDirty: true })
              }
              label={t('logistics.params.backhauls')}
              description={t('logistics.params.backhaulsHint')}
            />
          </div>
          {fleetError ? (
            <p role='alert' className='type-caption text-destructive'>
              {t('logistics.params.fleetRequired')}
            </p>
          ) : null}
        </fieldset>
      </Form>
    </FormDialog>
  );
}
