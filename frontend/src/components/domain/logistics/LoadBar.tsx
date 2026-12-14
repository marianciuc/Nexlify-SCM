import { TriangleAlert } from 'lucide-react';
import { useTranslation } from 'react-i18next';

import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

/** Figma LoadBar `Metric`. */
export type LoadMetric = 'weight' | 'pallets' | 'ldm' | 'volume';
/** Figma LoadBar `Level`: < 80 % Normal, 80–100 % High, > 100 % Over. */
export type LoadLevel = 'normal' | 'high' | 'over';

/** Threshold where the bar turns warning (fraction of capacity). */
export const LOAD_HIGH_THRESHOLD = 0.8;

/** `< 80 %` normal · `80–100 %` high · `> 100 %` over. Zero/negative capacity counts as over when loaded. */
export function loadLevel(value: number, capacity: number): LoadLevel {
  if (capacity <= 0) return value > 0 ? 'over' : 'normal';
  const ratio = value / capacity;
  if (ratio > 1) return 'over';
  if (ratio >= LOAD_HIGH_THRESHOLD) return 'high';
  return 'normal';
}

const UNIT: Record<LoadMetric, string> = { weight: 'kg', pallets: '', ldm: 'm', volume: 'm³' };
const DIGITS: Record<LoadMetric, number> = { weight: 0, pallets: 0, ldm: 1, volume: 1 };

const BAR_CLASS: Record<LoadLevel, string> = {
  normal: 'bg-status-success-fg',
  high: 'bg-status-warning-fg',
  over: 'bg-status-danger-fg',
};

export interface LoadBarProps {
  metric: LoadMetric;
  /** Current load in the metric unit (kg, pallets, loading metres, m³). */
  value: number;
  /** Vehicle capacity in the same unit. */
  capacity: number;
  /** Override the label (defaults to the metric name). */
  label?: string;
  className?: string;
}

/**
 * Vehicle utilisation bar (Figma LoadBar 19:2899): label, `value / capacity unit`, 8 px track and an
 * over-limit hint. Level is derived from the numbers — a plan over 100 % cannot be approved.
 */
export function LoadBar({ metric, value, capacity, label, className }: LoadBarProps) {
  const { t } = useTranslation();
  const level = loadLevel(value, capacity);
  const unit = UNIT[metric];
  const digits = DIGITS[metric];
  const fmt = (n: number) => formatNumber(n, { maximumFractionDigits: digits });
  const percent = capacity > 0 ? Math.min(100, (value / capacity) * 100) : value > 0 ? 100 : 0;
  const excess = Number((value - capacity).toFixed(digits));
  const excessText =
    metric === 'pallets' ? t('ops.load.pallets', { count: excess }) : `${fmt(excess)} ${unit}`;
  const name = label ?? t(`ops.load.metric.${metric}`);
  const amount = `${fmt(value)} / ${fmt(capacity)}${unit ? ` ${unit}` : ''}`;

  return (
    <div
      data-slot='load-bar'
      data-level={level}
      className={cn('flex w-full min-w-0 flex-col gap-1', className)}
    >
      <div className='type-caption-strong flex items-start gap-2'>
        <span className='min-w-0 flex-1 truncate text-muted-foreground'>{name}</span>
        <span
          className={cn(
            'shrink-0 tabular-nums',
            level === 'over' ? 'text-destructive' : 'text-foreground'
          )}
        >
          {amount}
        </span>
      </div>
      <div
        role='meter'
        aria-label={name}
        aria-valuemin={0}
        aria-valuemax={capacity}
        aria-valuenow={value}
        aria-valuetext={`${amount}, ${t(`ops.load.level.${level}`)}`}
        className='relative h-2 w-full overflow-hidden rounded-full bg-muted'
      >
        <div
          className={cn('absolute inset-y-0 left-0 rounded-full', BAR_CLASS[level])}
          style={{ width: `${percent}%` }}
        />
      </div>
      {level === 'over' && (
        <p className='type-caption flex items-center gap-1 text-destructive'>
          <TriangleAlert className='size-3 shrink-0' aria-hidden />
          {t('ops.load.over', { amount: excessText })}
        </p>
      )}
    </div>
  );
}
