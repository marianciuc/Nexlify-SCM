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

/** Swatch plate per state: done solid · current hatched · todo outline · error solid danger. */
const MARKER: Record<WizardStepState, string> = {
  done: 'swatch-solid text-primary-foreground [--swatch:var(--primary)]',
  current: 'swatch-hatched text-foreground [--swatch:var(--primary)]',
  todo: 'swatch-outline text-muted-foreground [--swatch:var(--border)]',
  error: 'swatch-solid text-background [--swatch:var(--status-danger-border)]',
};

/** One step: square swatch marker (✓ / number / !) + label + state line; current carries the signal marker. */
export function WizardStepperStep({ step, index, onSelect }: WizardStepperStepProps) {
  const { t } = useTranslation();
  const hint = step.hint ?? t(`form.wizard.${step.state}`);
  const clickable = Boolean(onSelect) && (step.state === 'done' || step.state === 'error');

  const body = (
    <>
      <span
        aria-hidden='true'
        data-form={step.state === 'done' || step.state === 'error' ? 'solid' : step.state === 'current' ? 'hatched' : 'outline'}
        className={cn(
          'relative flex size-7 shrink-0 items-center justify-center rounded-sm font-mono text-xs font-medium tabular-nums',
          MARKER[step.state]
        )}
      >
        {step.state === 'done' ? (
          <Check className='size-3.5' strokeWidth={3} />
        ) : step.state === 'error' ? (
          <CircleAlert className='size-3.5' strokeWidth={2.5} />
        ) : step.state === 'current' ? (
          <span className='flex size-4.5 items-center justify-center bg-card'>{index + 1}</span>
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
      className='-m-1 flex items-center gap-2.5 rounded-sm p-1 outline-none transition-colors duration-[140ms] hover:bg-accent/60 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2'
      aria-label={typeof step.label === 'string' ? t('form.wizard.goTo', { label: step.label }) : undefined}
    >
      {body}
    </button>
  ) : (
    <span
      className={cn(
        'relative flex items-center gap-2.5',
        // Current step = the 2px signal-yellow selection marker under the plate.
        step.state === 'current' && 'after:absolute after:inset-x-0 after:-bottom-1.5 after:h-0.5 after:bg-signal'
      )}
      aria-current={step.state === 'current' ? 'step' : undefined}
    >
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
                className={cn('h-px min-w-4 flex-1', index <= currentIndex ? 'h-0.5 bg-primary' : 'bg-border')}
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
          <span className='type-mono text-muted-foreground'>
            {t('form.wizard.progress', { current: currentIndex + 1, total: steps.length })}
          </span>
        </p>
        <Progress value={((currentIndex + 1) / Math.max(steps.length, 1)) * 100} className='h-1 rounded-none bg-muted' aria-hidden='true' />
      </div>
    </nav>
  );
}

WizardStepper.displayName = 'WizardStepper';
