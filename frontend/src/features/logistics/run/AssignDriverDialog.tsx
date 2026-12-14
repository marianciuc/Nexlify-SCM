import { zodResolver } from '@hookform/resolvers/zod';
import { Info } from 'lucide-react';
import * as React from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { z } from 'zod';

import { isApiError } from '@/api/http';
import {
  PLANNING_DRIVERS,
  useAssignTripMutation,
  usePlanningFleetQuery,
  type PlanningRun,
  type PlanTrip,
} from '@/api/logistics';
import { FormFieldSelect } from '@/components/forms/common';
import { FormDialog, toast, type OperationError } from '@/components/overlays';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import { Form } from '@/components/ui/form';

import { useLogisticsFormat } from '../shared/format';

const makeSchema = (driverRequired: string, vehicleRequired: string) =>
  z.object({
    driver: z.string().min(1, driverRequired),
    plate: z.string().min(1, vehicleRequired),
  });
type Values = z.infer<ReturnType<typeof makeSchema>>;

export interface AssignDriverDialogProps {
  run: PlanningRun;
  trip: PlanTrip;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}

/**
 * DLG-405 Kierowca i pojazd: drivers and vehicles free on the date, vehicle type must match the plan;
 * 409 = the vehicle already has a trip that day (82 DLG-405 X, Figma X1 132:49500).
 */
export function AssignDriverDialog({ run, trip, open, onOpenChange }: AssignDriverDialogProps) {
  const { t } = useTranslation();
  const fmt = useLogisticsFormat();
  const fleet = usePlanningFleetQuery(run.date);
  const assign = useAssignTripMutation();
  const [error, setError] = React.useState<OperationError | null>(null);
  const schema = React.useMemo(
    () => makeSchema(t('logistics.assign.driverRequired'), t('logistics.assign.vehicleRequired')),
    [t]
  );
  const form = useForm<Values>({
    resolver: zodResolver(schema),
    defaultValues: { driver: '', plate: '' },
  });
  const dayMonth = fmt.shortDate(run.date).slice(0, 5);

  const otherTrips = run.trips.filter(other => other.id !== trip.id);
  const busyDrivers = new Set(otherTrips.map(other => other.driver).filter(Boolean));

  React.useEffect(() => {
    if (!open) return;
    setError(null);
    const firstFree = PLANNING_DRIVERS.find(
      d => !busyDrivers.has(d.name) && !fleet.data?.drivers.find(x => x.id === d.id)?.busyTripId
    );
    form.reset({ driver: trip.driver ?? firstFree?.name ?? '', plate: trip.plate });
    // Reset only when the dialog opens for a trip.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, trip.id]);

  const vehicles = (fleet.data?.vehicles ?? []).filter(v => v.type === trip.vehicleType);
  const takenInPlan = (plate: string) => otherTrips.find(other => other.plate === plate);
  const blocked = vehicles.map(v => ({ v, other: takenInPlan(v.plate) })).find(x => x.other);

  const submit = form.handleSubmit(async values => {
    setError(null);
    try {
      await assign.mutateAsync({
        runId: run.id,
        tripId: trip.id,
        driver: values.driver,
        plate: values.plate,
      });
      onOpenChange(false);
      toast.success(t('logistics.assign.toast'));
    } catch (e) {
      if (isApiError(e) && e.status === 409) {
        const detail = JSON.parse(e.detail) as { plate: string; date: string; trip: string };
        setError({
          title: t('logistics.assign.conflictTitle'),
          description: t('logistics.assign.conflictBody', detail),
        });
      } else setError({ title: t('dialog.operationError') });
    }
  });

  return (
    <FormDialog
      open={open}
      onOpenChange={onOpenChange}
      title={t('logistics.assign.title')}
      description={t('logistics.assign.description', {
        trip: trip.id,
        date: fmt.planDate(run.date),
        type: t(`logistics.common.vehicleType.${trip.vehicleType}`),
      })}
      submitLabel={t('logistics.assign.submit')}
      onSubmit={() => void submit()}
      submitting={assign.isPending}
      error={error}
    >
      <Form {...form}>
        <FormFieldSelect
          control={form.control}
          name='driver'
          required
          label={t('logistics.assign.driver')}
          placeholder={t('logistics.assign.placeholder')}
          className='sm:w-60'
          options={(fleet.data?.drivers ?? []).map(d => {
            const planTrip = otherTrips.find(other => other.driver === d.name)?.id ?? d.busyTripId;
            return {
              value: d.name,
              disabled: Boolean(planTrip),
              label: planTrip
                ? t('logistics.assign.driverBusy', { name: d.name, trip: planTrip })
                : t('logistics.assign.driverFree', { name: d.name, date: dayMonth }),
            };
          })}
        />
        <FormFieldSelect
          control={form.control}
          name='plate'
          required
          label={t('logistics.assign.vehicle')}
          description={t('logistics.assign.vehicleHint')}
          placeholder={t('logistics.assign.placeholder')}
          className='sm:w-60'
          options={vehicles.map(v => {
            const other = takenInPlan(v.plate);
            return {
              value: v.plate,
              disabled: Boolean(other),
              label: other
                ? t('logistics.assign.vehicleBusy', { plate: v.plate, trip: other.id })
                : t('logistics.assign.vehicleOption', {
                    plate: v.plate,
                    description: v.description,
                  }),
            };
          })}
        />
        {blocked?.other ? (
          <Alert tone='info'>
            <Info aria-hidden />
            <AlertTitle>
              {t('logistics.assign.busyTitle', { plate: blocked.v.plate, trip: blocked.other.id })}
            </AlertTitle>
            <AlertDescription>{t('logistics.assign.busyBody')}</AlertDescription>
          </Alert>
        ) : null}
      </Form>
    </FormDialog>
  );
}
