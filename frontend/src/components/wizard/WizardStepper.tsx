import { Check, CircleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Progress } from '@/components/ui/progress';
import { cn } from '@/lib/utils';

/** Figma `WizardStepper/Step` (17:2865) State. */
export type WizardStepState = 'done' | 'current' | 'todo' | 'error';

export interface WizardStep {
  id: string;
  label: React.ReactNode;
  state: WizardStepState;
  /** Sub-label override; defaults to Ukończono / W toku / Do zrobienia / Popraw błędy ("Uzupełnij 2 pola"). */
  hint?: React.ReactNode;
}

export interface WizardStepperStepProps {
  step: WizardStep;
  index: number;
  /** Done (and error) steps are clickable — go back to that step. */
  onSelect?: (index: number) => void;
}

const MARKER: Record<WizardStepState, string> = {
  done: 'bg-primary text-primary-foreground',
  current: 'border-2 border-primary bg-background text-primary',
  todo: 'border border-border bg-background text-muted-foreground',
  error: 'border border-destructive bg-status-danger-bg text-destructive',
};

/** One step: marker (✓ / number / !) + label + state line. */
export function WizardStepperStep({ step, index, onSelect }: WizardStepperStepProps) {
  const { t } = useTranslation();
  const hint = step.hint ?? t(`form.wizard.${step.state}`);
  const clickable = Boolean(onSelect) && (step.state === 'done' || step.state === 'error');

  const body = (
    <>
      <span
        aria-hidden='true'
        className={cn('flex size-7 shrink-0 items-center justify-center rounded-full type-caption-strong', MARKER[step.state])}
      >
        {step.state === 'done' ? (
          <Check className='size-3.5' />
        ) : step.state === 'error' ? (
          <CircleAlert className='size-3.5' />
        ) : (
          index + 1
        )}
      </span>
      <span className='grid text-left'>
        <span
          className={cn(
            'whitespace-nowrap',
            step.state === 'current' ? 'type-body-strong text-foreground' : 'type-body',
            step.state === 'done' && 'text-foreground',
            step.state === 'todo' && 'text-muted-foreground',
            step.state === 'error' && 'text-destructive'
          )}
        >
          {step.label}
        </span>
        <span className={cn('whitespace-nowrap type-caption', step.state === 'error' ? 'text-destructive' : 'text-muted-foreground')}>
          {hint}
        </span>
      </span>
    </>
  );

  return clickable ? (
    <button
      type='button'
      onClick={() => onSelect?.(index)}
      className='-m-1 flex items-center gap-2.5 rounded-md p-1 outline-none hover:bg-accent focus-visible:ring-[3px] focus-visible:ring-ring/50'
      aria-label={typeof step.label === 'string' ? t('form.wizard.goTo', { label: step.label }) : undefined}
    >
      {body}
    </button>
  ) : (
    <span className='flex items-center gap-2.5' aria-current={step.state === 'current' ? 'step' : undefined}>
      {body}
    </span>
  );
}

WizardStepperStep.displayName = 'WizardStepperStep';

export interface WizardStepperProps extends Omit<React.ComponentProps<'nav'>, 'children'> {
  /** 3, 4 or 5 steps (Figma `WizardStepper` 17:2956 Steps). */
  steps: WizardStep[];
  onStepSelect?: (index: number) => void;
}

/**
 * Horizontal wizard progress. Connectors: primary up to the current step, border after it.
 * Below `md` collapses to "Krok 2 z 4" + Progress (Figma description: mobile = Progress Steps).
 */
export function WizardStepper({ steps, onStepSelect, className, ...props }: WizardStepperProps) {
  const { t } = useTranslation();
  const currentIndex = Math.max(
    0,
    steps.findIndex(s => s.state === 'current')
  );
  const current = steps[currentIndex];

  return (
    <nav data-slot='wizard-stepper' aria-label={props['aria-label']} className={cn('w-full', className)} {...props}>
      <ol className='hidden items-center gap-3 md:flex'>
        {steps.map((step, index) => (
          <React.Fragment key={step.id}>
            {index > 0 ? (
              <li
                aria-hidden='true'
                className={cn('h-0.5 min-w-4 flex-1 rounded-full', index <= currentIndex ? 'bg-primary' : 'bg-border')}
              />
            ) : null}
            <li className='shrink-0'>
              <WizardStepperStep step={step} index={index} onSelect={onStepSelect} />
            </li>
          </React.Fragment>
        ))}
      </ol>
      <div className='grid gap-2 md:hidden'>
        <p className='flex items-baseline justify-between gap-2'>
          <span className='type-body-strong text-foreground'>{current?.label}</span>
          <span className='type-caption text-muted-foreground'>
            {t('form.wizard.progress', { current: currentIndex + 1, total: steps.length })}
          </span>
        </p>
        <Progress value={((currentIndex + 1) / Math.max(steps.length, 1)) * 100} className='h-1.5 bg-muted' aria-hidden='true' />
      </div>
    </nav>
  );
}

WizardStepper.displayName = 'WizardStepper';
