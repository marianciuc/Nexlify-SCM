import { AlarmClock, Clock, Hourglass, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { formatCountdown, type DateInput } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `CountdownTimer` (18:2932) `State`: > 1 h neutral, ≤ 1 h warning, past the deadline danger. */
export type CountdownState = 'Normal' | 'Warning' | 'Overdue';

const HOUR = 3_600_000;
const MINUTE = 60_000;

export function countdownState(remainingMs: number): CountdownState {
  if (remainingMs <= 0) return 'Overdue';
  if (remainingMs <= HOUR) return 'Warning';
  return 'Normal';
}

/**
 * Screen-reader announcement cadence (85 §8): once per minute, every 30 s in the last 5 minutes;
 * never every second. Returns the bucket id — the live text changes only when the bucket changes.
 */
export function announcementBucket(remainingMs: number): string {
  if (remainingMs <= 0) return 'overdue';
  if (remainingMs <= 5 * MINUTE) return `s${Math.ceil(remainingMs / 30_000)}`;
  return `m${Math.ceil(remainingMs / MINUTE)}`;
}

const STATE_CLASS: Record<CountdownState, string> = {
  Normal: 'bg-status-neutral-bg border-status-neutral-border text-status-neutral-fg',
  Warning: 'bg-status-warning-bg border-status-warning-border text-status-warning-fg',
  Overdue: 'bg-status-danger-bg border-status-danger-border text-status-danger-fg',
};

const STATE_ICON: Record<CountdownState, LucideIcon> = {
  Normal: Clock,
  Warning: Hourglass,
  Overdue: AlarmClock,
};

const toMs = (value: DateInput) => (value instanceof Date ? value.getTime() : new Date(value as string | number).getTime());

export interface CountdownTimerProps extends Omit<React.ComponentProps<'div'>, 'children'> {
  deadline: DateInput;
  /** What the deadline is for: `do końca okna płatności`, `SLA odpowiedzi na spór`. */
  label?: React.ReactNode;
  /** Called once when the deadline passes. */
  onExpire?: () => void;
}

/**
 * Countdown to a deadline (payment window, RFQ deadline, cut-off, SLA): `Zostało 03:12:45`, from 48 h
 * `Zostało 2 dni 4 godz.`, after the deadline `Po terminie 00:42:10`. The visible value ticks every second
 * (`aria-hidden`); a polite live region repeats it once per minute (every 30 s in the last 5 min).
 */
export function CountdownTimer({ deadline, label, onExpire, className, ...props }: CountdownTimerProps) {
  const { t } = useTranslation();
  const target = toMs(deadline);
  const [now, setNow] = React.useState(() => Date.now());

  React.useEffect(() => {
    setNow(Date.now());
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, [target]);

  const remaining = target - now;
  const state = countdownState(remaining);
  const Icon = STATE_ICON[state];
  const text =
    state === 'Overdue'
      ? t('domain.countdown.overdue', { value: formatCountdown(Math.max(-remaining, 1000), { prefix: false }) })
      : formatCountdown(remaining);

  // Live text: recomputed only when the announcement bucket changes.
  const bucket = announcementBucket(remaining);
  const [announcement, setAnnouncement] = React.useState(text);
  const lastBucket = React.useRef(bucket);
  React.useEffect(() => {
    if (lastBucket.current === bucket) return;
    lastBucket.current = bucket;
    setAnnouncement(text);
  }, [bucket, text]);

  const expired = state === 'Overdue';
  const fired = React.useRef(false);
  React.useEffect(() => {
    if (expired && !fired.current) {
      fired.current = true;
      onExpire?.();
    }
    if (!expired) fired.current = false;
  }, [expired, onExpire]);

  return (
    <div
      data-slot='countdown-timer'
      data-state={state}
      className={cn('inline-flex w-fit items-center gap-2 rounded-md border px-2.5 py-1.5', STATE_CLASS[state], className)}
      {...props}
    >
      <Icon aria-hidden='true' className='size-4 shrink-0' />
      <span aria-hidden='true' className='type-mono-strong tabular-nums whitespace-nowrap'>
        {text}
      </span>
      {label ? <span className='type-caption'>{label}</span> : null}
      <span className='sr-only' role='timer' aria-live='polite' aria-atomic='true'>
        {announcement}
      </span>
    </div>
  );
}

CountdownTimer.displayName = 'CountdownTimer';
