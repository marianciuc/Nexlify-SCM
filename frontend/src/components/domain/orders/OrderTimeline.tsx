import { Check, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { getStatusMeta, type StatusCode } from '@/components/status/status-meta';
import { cn } from '@/lib/utils';

/** Figma `OrderTimeline/Step` (18:2834) `State`. */
export type TimelineStepState = 'Done' | 'Current' | 'Future' | 'Failed';
/** Figma `OrderTimeline` (18:2904) `Orientation`. */
export type TimelineOrientation = 'Vertical' | 'Horizontal';

export interface TimelineStep {
  key: string;
  label: React.ReactNode;
  state: TimelineStepState;
  /** Date + actor (`18.11.2026, 09:42 · Anna Kowalska`) or plan (`planowane 19.11.2026`). Vertical only. */
  meta?: React.ReactNode;
}

type OrderStatus = StatusCode<'order'>;

/** Happy path shown on the order card (81 §3 order machine). */
export const ORDER_TIMELINE_PATH = ['SUBMITTED', 'PAID', 'IN_PROCESSING', 'SHIPPED', 'DELIVERED'] as const satisfies readonly OrderStatus[];
type PathStatus = (typeof ORDER_TIMELINE_PATH)[number];

/**
 * Status → index of the step that is in progress (`Current`); steps before it are `Done`.
 * `ORDER_TIMELINE_PATH.length` = everything done.
 */
const CURRENT_INDEX: Partial<Record<OrderStatus, number>> = {
  DRAFT: 0,
  SUBMITTED: 1,
  RESERVED: 1,
  RISK_REVIEW: 1,
  AWAITING_PAYMENT: 1,
  PAID: 2,
  IN_PROCESSING: 2,
  SHIPPED: 3,
  DELIVERED: 5,
  COMPLETED: 5,
  DISPUTED: 5,
};

export interface OrderTimelineOptions {
  /** Meta line per path status (date · actor, or `planowane …`). */
  meta?: Partial<Record<PathStatus | OrderStatus, React.ReactNode>>;
  /** For CANCELLED / CANCELLED_OUT_OF_STOCK: the path step at which the order stopped (default: first open step). */
  stoppedAt?: PathStatus;
  /** Translate function for status labels (`status.order.*`). */
  t: (key: string) => string;
}

/**
 * Builds the steps from the current order status: labels come from the status registry (`status.order.*`),
 * failure statuses (PAYMENT_FAILED, CANCELLED*, DISPUTED) render a `Failed` step with their own label.
 */
export function orderTimelineSteps(status: OrderStatus, { meta = {}, stoppedAt, t }: OrderTimelineOptions): TimelineStep[] {
  const label = (code: OrderStatus) => {
    const m = getStatusMeta('order', code);
    return m ? t(m.labelKey) : code;
  };
  const step = (code: PathStatus, state: TimelineStepState): TimelineStep => ({ key: code, label: label(code), state, meta: meta[code] });

  let failedIndex = -1;
  let failedCode: OrderStatus | null = null;
  let current = CURRENT_INDEX[status] ?? 0;
  if (status === 'PAYMENT_FAILED') {
    failedIndex = 1;
    failedCode = status;
  } else if (status === 'CANCELLED' || status === 'CANCELLED_OUT_OF_STOCK') {
    failedIndex = stoppedAt ? ORDER_TIMELINE_PATH.indexOf(stoppedAt) : 1;
    failedCode = status;
  }
  if (failedIndex >= 0) current = failedIndex;

  const steps = ORDER_TIMELINE_PATH.map((code, i): TimelineStep => {
    if (i === failedIndex && failedCode) return { key: code, label: label(failedCode), state: 'Failed', meta: meta[failedCode] ?? meta[code] };
    if (i < current) return step(code, 'Done');
    if (i === current && status !== 'DRAFT' && failedIndex < 0) return step(code, 'Current');
    return step(code, 'Future');
  });
  if (status === 'DISPUTED') steps.push({ key: 'DISPUTED', label: label('DISPUTED'), state: 'Failed', meta: meta.DISPUTED });
  return failedIndex >= 0 ? steps.slice(0, failedIndex + 1) : steps;
}

const STATE_SR: Record<TimelineStepState, string> = {
  Done: 'form.wizard.done',
  Current: 'form.wizard.current',
  Future: 'form.wizard.todo',
  Failed: 'domain.timeline.failed',
};

/**
 * Square enamel swatch per state (form = state, never colour alone):
 * done solid · current hatched · upcoming outline · failed solid danger with ×.
 */
function Dot({ state }: { state: TimelineStepState }) {
  const base = 'flex size-5 shrink-0 items-center justify-center rounded-sm';
  if (state === 'Done') {
    return (
      <span data-form='solid' className={cn(base, 'swatch-solid text-primary-foreground [--swatch:var(--primary)]')}>
        <Check aria-hidden='true' className='size-3' strokeWidth={3} />
      </span>
    );
  }
  if (state === 'Current') {
    return <span data-form='hatched' className={cn(base, 'swatch-hatched [--swatch:var(--primary)]')} />;
  }
  if (state === 'Failed') {
    return (
      <span data-form='solid' className={cn(base, 'swatch-solid text-background [--swatch:var(--status-danger-border)]')}>
        <X aria-hidden='true' className='size-3' strokeWidth={3} />
      </span>
    );
  }
  return <span data-form='outline' className={cn(base, 'swatch-outline bg-card [--swatch:var(--border)]')} />;
}

const LABEL_CLASS: Record<TimelineStepState, string> = {
  Done: 'text-foreground',
  Current: 'font-medium text-foreground',
  Future: 'text-muted-foreground',
  Failed: 'text-status-danger-fg',
};

export interface OrderTimelineProps extends Omit<React.ComponentProps<'ol'>, 'children'> {
  steps: ReadonlyArray<TimelineStep>;
  orientation?: TimelineOrientation;
}

/** Order / shipment / transfer timeline: vertical on the order card (SCR-108), horizontal in tracking headers (SCR-314). */
export function OrderTimeline({ steps, orientation = 'Vertical', className, ...props }: OrderTimelineProps) {
  const { t } = useTranslation();
  const vertical = orientation === 'Vertical';
  return (
    <ol
      data-slot='order-timeline'
      data-orientation={orientation}
      className={cn(vertical ? 'flex flex-col' : 'flex w-full items-start', className)}
      {...props}
    >
      {steps.map((s, i) => {
        const last = i === steps.length - 1;
        // The segment after a step is filled when the step is done (progress has passed it).
        const filled = s.state === 'Done';
        const sr = <span className='sr-only'>{` — ${t(STATE_SR[s.state])}`}</span>;
        if (vertical) {
          return (
            <li key={s.key} data-state={s.state} aria-current={s.state === 'Current' ? 'step' : undefined} className='flex gap-3'>
              <div className='flex flex-col items-center' aria-hidden='true'>
                <Dot state={s.state} />
                {!last ? <span className={cn('min-h-8 flex-1', filled ? 'w-0.5 bg-primary' : 'w-px bg-border')} /> : null}
              </div>
              <div className={cn('flex min-w-0 flex-1 flex-col gap-0.5', !last && 'pb-3')}>
                <span className={cn('type-body', LABEL_CLASS[s.state])}>
                  {s.label}
                  {sr}
                </span>
                {s.meta ? <span className='type-caption text-muted-foreground tabular-nums'>{s.meta}</span> : null}
              </div>
            </li>
          );
        }
        return (
          <React.Fragment key={s.key}>
            <li data-state={s.state} aria-current={s.state === 'Current' ? 'step' : undefined} className='flex min-w-0 flex-col items-center gap-1.5'>
              <span aria-hidden='true'>
                <Dot state={s.state} />
              </span>
              <span className={cn('type-caption text-center sm:whitespace-nowrap', LABEL_CLASS[s.state])}>
                {s.label}
                {sr}
              </span>
            </li>
            {!last ? <li aria-hidden='true' role='presentation' className={cn('mx-2 min-w-4 flex-1', filled ? 'mt-[9px] h-0.5 bg-primary' : 'mt-[9.5px] h-px bg-border')} /> : null}
          </React.Fragment>
        );
      })}
    </ol>
  );
}

OrderTimeline.displayName = 'OrderTimeline';
