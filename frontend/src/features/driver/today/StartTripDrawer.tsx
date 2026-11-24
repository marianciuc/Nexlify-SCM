import { Navigation } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useStartTripMutation, type DriverTrip } from '@/api/driver';
import { Field } from '@/components/forms/FormField';
import { NumberStepper } from '@/components/forms/NumberStepper';
import { MobileDrawer } from '@/components/overlays';
import { Checkbox } from '@/components/ui/checkbox';
import { Label } from '@/components/ui/label';

import { DrawerActions } from '../components/DrawerActions';
import { driverToast } from '../toast';

const CHECKS = ['lights', 'safety', 'documents'] as const;

export interface StartTripDrawerProps {
  trip: DriverTrip;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  onStarted: () => void;
}

/** DLG-501 Rozpocznij kurs (Figma 91:31800): odometer + vehicle checklist → trip IN_PROGRESS (84 DLG-501.01 → SCR-502). */
export function StartTripDrawer({ trip, open, onOpenChange, onStarted }: StartTripDrawerProps) {
  const { t } = useTranslation();
  const start = useStartTripMutation();
  const formId = React.useId();
  const [odometer, setOdometer] = React.useState<number | undefined>(trip.odometer);
  const [checked, setChecked] = React.useState<string[]>([...CHECKS]);
  const [submitted, setSubmitted] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setOdometer(trip.odometer);
      setChecked([...CHECKS]);
      setSubmitted(false);
    }
  }, [open, trip.odometer]);

  const odometerError =
    submitted && (odometer === undefined || odometer < trip.odometer)
      ? t('driver.start.odometerError', { min: trip.odometer })
      : undefined;
  const checklistError =
    submitted && checked.length < CHECKS.length ? t('driver.start.checklistError') : undefined;

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitted(true);
    if (odometer === undefined || odometer < trip.odometer || checked.length < CHECKS.length)
      return;
    start.mutate(
      { odometer, checklist: checked },
      {
        onSuccess: () => {
          driverToast.success(t('driver.today.started', { number: trip.number }));
          onStarted();
        },
      }
    );
  };

  return (
    <MobileDrawer
      open={open}
      onOpenChange={onOpenChange}
      title={t('driver.start.title')}
      description={t('driver.start.description', { number: trip.number, plate: trip.vehiclePlate })}
      footer={
        <DrawerActions
          formId={formId}
          submitLabel={t('driver.start.submit')}
          submitIcon={Navigation}
          onCancel={() => onOpenChange(false)}
          pending={start.isPending}
        />
      }
    >
      <form id={formId} onSubmit={submit} noValidate className='flex flex-col gap-6 pt-2'>
        <Field label={t('driver.start.odometer')} error={odometerError} required>
          <NumberStepper
            size='driver'
            value={odometer}
            onValueChange={setOdometer}
            min={0}
            step={1}
            hint={null}
            className='w-[196px]'
          />
        </Field>
        <fieldset
          className='flex flex-col gap-3'
          aria-describedby={checklistError ? `${formId}-checks` : undefined}
        >
          <legend className='sr-only'>{t('driver.start.checklistLabel')}</legend>
          {CHECKS.map(id => (
            <div key={id} className='flex items-center gap-3'>
              <Checkbox
                id={`${formId}-${id}`}
                className='size-5'
                checked={checked.includes(id)}
                onCheckedChange={v =>
                  setChecked(prev =>
                    v === true ? [...new Set([...prev, id])] : prev.filter(c => c !== id)
                  )
                }
              />
              <Label
                htmlFor={`${formId}-${id}`}
                className='type-body-lg min-h-12 flex-1 cursor-pointer font-normal text-foreground'
              >
                {t(`driver.start.check.${id}`)}
              </Label>
            </div>
          ))}
          {checklistError ? (
            <p id={`${formId}-checks`} className='type-caption text-destructive'>
              {checklistError}
            </p>
          ) : null}
        </fieldset>
      </form>
    </MobileDrawer>
  );
}
