import { Minus, Plus } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `NumberStepper` (9:749): Size Default / Driver × State Default / Min / Max / Error. */
export type NumberStepperSize = 'default' | 'driver';

export interface NumberStepperProps
  extends Omit<React.ComponentProps<'div'>, 'onChange' | 'defaultValue' | 'children'> {
  value: number | undefined;
  onValueChange: (value: number) => void;
  /** Minimum = MOQ. Valid values are `min + k × step`. */
  min?: number;
  max?: number;
  /** Order multiple (krotność). */
  step?: number;
  size?: NumberStepperSize;
  /** Unit used in messages (`szt.`). */
  unit?: string;
  /** Helper text; defaults to "MOQ {min} · krotność {step}" when `step > 1`. Pass `null` to hide. */
  hint?: React.ReactNode | null;
  /** External error (e.g. from the form schema); overrides the built-in grid / bounds messages. */
  error?: string;
  disabled?: boolean;
  /** Accessible name of the input (required when there is no visible label). */
  'aria-label'?: string;
  id?: string;
  name?: string;
  'aria-describedby'?: string;
}

/** Nearest value on the grid `min + k·step` within `[min, max]`. */
export function nearestStep(value: number, min: number, step: number, max = Number.POSITIVE_INFINITY): number {
  const highest = Number.isFinite(max) ? min + Math.floor((max - min) / step) * step : Number.POSITIVE_INFINITY;
  const k = Math.round((value - min) / step);
  return Math.min(Math.max(min + k * step, min), highest);
}

/** Returns the validation message key + params for a value, or `null` when valid. */
export function stepperIssue(value: number | undefined, min: number, max: number | undefined, step: number) {
  if (value === undefined || Number.isNaN(value)) return null;
  if (value < min) return { key: 'form.stepper.belowMin' as const };
  if (max !== undefined && value > max) return { key: 'form.stepper.aboveMax' as const };
  if (step > 1 && (value - min) % step !== 0) {
    return { key: 'form.stepper.notMultiple' as const, nearest: nearestStep(value, min, step, max) };
  }
  return null;
}

/**
 * Quantity input with −/+ (MOQ, multiple, available stock). −/+ are disabled at the bounds; a typed value off
 * the grid stays and shows an error with the nearest valid value (Figma Error state).
 */
export function NumberStepper({
  value,
  onValueChange,
  min = 0,
  max,
  step = 1,
  size = 'default',
  unit = 'szt.',
  hint,
  error,
  disabled = false,
  className,
  id,
  name,
  'aria-label': ariaLabel,
  'aria-describedby': describedByProp,
  ...props
}: NumberStepperProps) {
  const { t } = useTranslation();
  const [draft, setDraft] = React.useState<string | null>(null);
  const autoId = React.useId();
  const inputId = id ?? `${autoId}-input`;
  const messageId = `${inputId}-message`;

  const current = value ?? min;
  const issue = stepperIssue(value, min, max, step);
  const message =
    error ??
    (issue
      ? t(issue.key, {
          min: formatNumber(min),
          max: formatNumber(max),
          step: formatNumber(step),
          unit,
          nearest: 'nearest' in issue ? formatNumber(issue.nearest) : '',
        })
      : undefined);
  const invalid = Boolean(message);
  const atMin = current <= min;
  const atMax = max !== undefined && current >= max;
  // Figma State=Max: the helper explains why + is disabled.
  const helper =
    hint === null
      ? null
      : atMax && hint === undefined
        ? t('form.stepper.aboveMax', { max: formatNumber(max), unit })
        : (hint ?? (step > 1 ? t('form.stepper.hint', { min: formatNumber(min), step: formatNumber(step) }) : null));

  const commit = (next: number) => {
    const clampedLow = Math.max(next, min);
    onValueChange(max !== undefined ? Math.min(clampedLow, max) : clampedLow);
  };

  /** −/+ always land on the grid. */
  const stepBy = (direction: 1 | -1) => {
    const onGrid = (current - min) % step === 0;
    const base = onGrid ? current : direction > 0 ? nearestStep(current - step / 2, min, step) : nearestStep(current + step / 2, min, step);
    commit(onGrid ? base + direction * step : base);
  };

  const commitDraft = () => {
    if (draft === null) return;
    const parsed = Number(draft.replace(',', '.'));
    setDraft(null);
    if (draft.trim() === '' || Number.isNaN(parsed)) return;
    // Out-of-range values are clamped; off-grid values are kept so the error can explain the grid.
    commit(Math.round(parsed));
  };

  const driver = size === 'driver';
  const buttonClass = cn(
    'flex shrink-0 items-center justify-center text-foreground outline-none transition-colors hover:bg-accent focus-visible:bg-accent focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring disabled:pointer-events-none disabled:opacity-40 [&_svg]:size-4',
    driver ? 'size-12' : 'size-9'
  );

  return (
    <div data-slot='number-stepper' data-size={size} className={cn('inline-flex flex-col gap-1', className)} {...props}>
      <div
        className={cn(
          'inline-flex w-fit items-stretch overflow-hidden rounded-md border bg-background shadow-xs',
          invalid ? 'border-destructive' : 'border-input',
          disabled && 'opacity-50'
        )}
      >
        <button
          type='button'
          className={buttonClass}
          onClick={() => stepBy(-1)}
          disabled={disabled || atMin}
          aria-label={t('form.stepper.decrement')}
          aria-controls={inputId}
        >
          <Minus aria-hidden='true' />
        </button>
        <input
          id={inputId}
          name={name}
          type='text'
          inputMode='numeric'
          role='spinbutton'
          aria-label={ariaLabel}
          aria-valuemin={min}
          aria-valuemax={max}
          aria-valuenow={value}
          aria-invalid={invalid || undefined}
          aria-describedby={[describedByProp, message || helper ? messageId : null].filter(Boolean).join(' ') || undefined}
          disabled={disabled}
          value={draft ?? (value === undefined ? '' : String(value).replace('.', ','))}
          onChange={e => setDraft(e.target.value.replace(/[^\d,.-]/g, ''))}
          onBlur={commitDraft}
          onKeyDown={e => {
            if (e.key === 'Enter') commitDraft();
            if (e.key === 'ArrowUp') {
              e.preventDefault();
              if (!atMax) stepBy(1);
            }
            if (e.key === 'ArrowDown') {
              e.preventDefault();
              if (!atMin) stepBy(-1);
            }
          }}
          className={cn(
            'border-x border-border bg-transparent text-center type-mono-strong tabular-nums text-foreground outline-none focus-visible:bg-accent/50',
            driver ? 'h-12 w-24' : 'h-9 w-18'
          )}
        />
        <button
          type='button'
          className={buttonClass}
          onClick={() => stepBy(1)}
          disabled={disabled || atMax}
          aria-label={t('form.stepper.increment')}
          aria-controls={inputId}
        >
          <Plus aria-hidden='true' />
        </button>
      </div>
      {message || helper ? (
        <p id={messageId} className={cn('type-caption', invalid ? 'text-destructive' : 'text-muted-foreground')}>
          {message ?? helper}
        </p>
      ) : null}
    </div>
  );
}

NumberStepper.displayName = 'NumberStepper';
