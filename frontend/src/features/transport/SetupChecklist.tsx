import { Link } from '@tanstack/react-router';
import { Check, Circle } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { useCarrierScope, useDepotsQuery, useFleetDriversQuery, useVehiclesQuery } from '@/api/logistics';
import { Section } from '@/components/layout/Section';
import { buttonVariants } from '@/components/ui/button-variants';
import { useLogisticsPath } from '@/features/logistics/shared/base';
import { cn } from '@/lib/utils';

export type SetupStepId = 'depot' | 'vehicle' | 'driver' | 'selfDelivery';

export interface SetupStep {
  id: SetupStepId;
  done: boolean;
}

/** Order of the first-run steps of a partner fleet (WS-6 §8): depot, vehicle, driver, then "Dostawa własna". */
export const SETUP_ORDER: readonly SetupStepId[] = ['depot', 'vehicle', 'driver', 'selfDelivery'];

/** The first step that is not done yet; null when every step is. */
export function firstMissingStep(steps: readonly SetupStep[]): SetupStepId | null {
  return steps.find(step => !step.done)?.id ?? null;
}

/** Where each step is done: the screen of the fleet and the dialog that opens there (`?dialog=`). */
const TARGET: Record<SetupStepId, { path: '/depots' | '/fleet' | '/drivers' | '/settings'; dialog?: string }> = {
  depot: { path: '/depots', dialog: 'DLG-409' },
  vehicle: { path: '/fleet', dialog: 'DLG-406' },
  driver: { path: '/drivers', dialog: 'DLG-408' },
  selfDelivery: { path: '/settings' },
};

/**
 * Checklist of the first run of a partner fleet: depot -> vehicle -> driver -> "Dostawa własna". The first missing step
 * is highlighted (`aria-current='step'`) and carries the action that does it.
 */
export function SetupChecklist({ steps }: { steps: readonly SetupStep[] }) {
  const { t } = useTranslation();
  const lp = useLogisticsPath();
  const current = firstMissingStep(steps);
  return (
    <Section title={t('transport.setup.title')} description={t('transport.setup.description')} data-testid='setup-checklist'>
      <ol className='flex flex-col gap-2'>
        {steps.map((step, index) => {
          const isCurrent = step.id === current;
          const target = TARGET[step.id];
          return (
            <li
              key={step.id}
              data-step={step.id}
              data-done={step.done || undefined}
              aria-current={isCurrent ? 'step' : undefined}
              className={cn(
                'flex flex-wrap items-center gap-3 rounded-md border px-3 py-2',
                isCurrent ? 'border-primary bg-accent/40' : 'border-border',
                step.done && 'text-muted-foreground'
              )}
            >
              <span
                aria-hidden
                className={cn(
                  'flex size-6 shrink-0 items-center justify-center rounded-full border',
                  step.done ? 'border-transparent bg-status-success-bg text-status-success-fg' : 'border-border'
                )}
              >
                {step.done ? <Check className='size-3.5' /> : <Circle className='size-3 opacity-0' />}
              </span>
              <span className='flex min-w-0 flex-1 flex-col'>
                <span className={cn('type-body-strong', step.done && 'line-through decoration-muted-foreground/50')}>
                  {index + 1}. {t(`transport.setup.steps.${step.id}.title`)}
                </span>
                {isCurrent ? <span className='type-caption text-muted-foreground'>{t(`transport.setup.steps.${step.id}.hint`)}</span> : null}
              </span>
              {step.done ? (
                <span className='sr-only'>{t('transport.setup.done')}</span>
              ) : isCurrent ? (
                <Link
                  to={lp(target.path)}
                  search={(target.dialog ? { dialog: target.dialog } : {}) as never}
                  className={buttonVariants({ size: 'sm' })}
                >
                  {t(`transport.setup.steps.${step.id}.action`)}
                </Link>
              ) : null}
            </li>
          );
        })}
      </ol>
    </Section>
  );
}
SetupChecklist.displayName = 'SetupChecklist';

/**
 * The checklist of the signed-in fleet: shown for a partner only, and only until a depot, a vehicle and a driver exist.
 * "Dostawa własna" is the last step; its state lives on the settings screen, so here it only guides.
 */
export function PartnerSetupChecklist() {
  const scope = useCarrierScope();
  const depots = useDepotsQuery();
  const vehicles = useVehiclesQuery();
  const drivers = useFleetDriversQuery();
  if (scope.data?.kind !== 'PARTNER' || !depots.data || !vehicles.data || !drivers.data) return null;
  const steps: SetupStep[] = [
    { id: 'depot', done: depots.data.length > 0 },
    { id: 'vehicle', done: vehicles.data.some(v => v.status !== 'RETIRED') },
    { id: 'driver', done: drivers.data.some(d => d.status === 'ACTIVE' || d.status === 'ON_ROUTE') },
    { id: 'selfDelivery', done: false },
  ];
  if (steps.slice(0, 3).every(step => step.done)) return null;
  return <SetupChecklist steps={steps} />;
}
PartnerSetupChecklist.displayName = 'PartnerSetupChecklist';
