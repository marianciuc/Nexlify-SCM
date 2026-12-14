import { ShieldAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { marginLevel } from '@/components/status/tier-levels';
import { formatDate, formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma `MarginMeter` (18:2722) `Level`. */
export type MarginMeterLevel = 'Good' | 'Low' | 'Below' | 'Override';

/** Platform thresholds (81 §3.1): ≥ 10 % target, 5–10 % low, < 5 % below minimum (blocks saving). */
export const MARGIN_TARGET = 10;
export const MARGIN_MINIMUM = 5;
/** The track spans 0–20 %: zones 0–5 / 5–10 / 10–20 (Figma 68 / 68 / 138 px of 280). */
const SCALE_MAX = 20;

export interface MarginOverride {
  approvedBy: string;
  approvedAt: string | Date;
}

/** Level for a margin in percent points; an approved override only matters below the minimum. */
export function marginMeterLevel(percent: number, override?: MarginOverride | null): MarginMeterLevel {
  const level = marginLevel(percent);
  if (level === 'Good') return 'Good';
  if (level === 'Mid') return 'Low';
  return override ? 'Override' : 'Below';
}

/** Whether a margin blocks saving (below minimum without an approved exception). */
export const marginBlocksSave = (percent: number, override?: MarginOverride | null) => marginMeterLevel(percent, override) === 'Below';

const VALUE_CLASS: Record<MarginMeterLevel, string> = {
  Good: 'text-status-success-fg',
  Low: 'text-status-warning-fg',
  Below: 'text-status-danger-fg',
  Override: 'text-status-warning-fg',
};

const MARKER_CLASS: Record<MarginMeterLevel, string> = {
  Good: 'bg-status-success-fg',
  Low: 'bg-status-warning-fg',
  Below: 'bg-status-danger-fg',
  Override: 'bg-status-warning-fg',
};

export interface MarginMeterProps extends Omit<React.ComponentProps<'div'>, 'children'> {
  /** Margin in percent points (`14.2`). */
  percent: number;
  override?: MarginOverride | null;
  label?: React.ReactNode;
}

/** Margin gauge (SCR-203, DLG-204): red / amber / green zones with a value marker and the rule under it. */
export function MarginMeter({ percent, override, label, className, ...props }: MarginMeterProps) {
  const { t } = useTranslation();
  const level = marginMeterLevel(percent, override);
  const value = `${formatNumber(percent, { maximumFractionDigits: 1 })}\u00a0%`;
  const position = Math.min(Math.max(percent / SCALE_MAX, 0), 1) * 100;
  const zone = (from: number, to: number) => `${((to - from) / SCALE_MAX) * 100}%`;

  const hint =
    level === 'Override' && override
      ? t('domain.margin.approvedBy', { name: override.approvedBy, date: formatDate(override.approvedAt) })
      : t(`domain.margin.hint.${level}`, { target: MARGIN_TARGET, minimum: MARGIN_MINIMUM });
  const hintId = React.useId();

  return (
    <div data-slot='margin-meter' data-level={level} className={cn('flex w-full max-w-[280px] flex-col gap-1.5', className)} {...props}>
      <div className='flex items-center gap-2'>
        <span className='flex-1 type-caption-strong text-muted-foreground'>{label ?? t('domain.margin.label')}</span>
        <span className={cn('type-body-strong tabular-nums', VALUE_CLASS[level])}>{value}</span>
        {level === 'Override' ? (
          <span className='inline-flex items-center gap-1 rounded-sm bg-status-warning-bg px-1.5 type-caption-strong text-status-warning-fg'>
            <ShieldAlert aria-hidden='true' className='size-3' />
            {t('domain.margin.override')}
          </span>
        ) : null}
      </div>
      <div
        role='meter'
        aria-label={typeof label === 'string' ? label : t('domain.margin.label')}
        aria-valuemin={0}
        aria-valuemax={SCALE_MAX}
        aria-valuenow={percent}
        aria-valuetext={value}
        aria-describedby={hintId}
        className='relative h-2 w-full'
      >
        <div className='flex h-2 w-full gap-0.5 overflow-hidden rounded-full'>
          <span className='h-full bg-status-danger-border' style={{ width: zone(0, MARGIN_MINIMUM) }} />
          <span className='h-full bg-status-warning-border' style={{ width: zone(MARGIN_MINIMUM, MARGIN_TARGET) }} />
          <span className='h-full flex-1 bg-status-success-border' />
        </div>
        <span
          aria-hidden='true'
          className={cn('absolute -top-[3px] h-3.5 w-1 -translate-x-1/2 rounded-[2px]', MARKER_CLASS[level])}
          style={{ left: `${position}%` }}
        />
      </div>
      <p id={hintId} className={cn('type-caption', level === 'Below' ? 'text-destructive' : 'text-muted-foreground')}>
        {hint}
      </p>
    </div>
  );
}

MarginMeter.displayName = 'MarginMeter';
