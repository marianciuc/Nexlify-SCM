import { TrendingUp, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { ErrorState } from '@/components/feedback/ErrorState';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';

import { chartColorVar, type ChartColor } from './chart-types';

export interface ChartLegendEntry {
  label: React.ReactNode;
  color: ChartColor;
}

export interface ChartCardProps {
  /** heading/3, e.g. "Wartość zamówień". */
  title: React.ReactNode;
  /** caption, e.g. "Ostatnie 6 miesięcy · netto". */
  description?: React.ReactNode;
  /** Right side of the header (period select, export). */
  actions?: React.ReactNode;
  /** Legend under the plot (8 px squares + caption). Donut renders its own legend. */
  legend?: ChartLegendEntry[];
  /** Figma Chart Type=Empty — "Za mało danych" in a muted plot area. */
  empty?: boolean;
  emptyTitle?: React.ReactNode;
  emptyText?: React.ReactNode;
  emptyIcon?: LucideIcon;
  loading?: boolean;
  error?: boolean;
  correlationId?: string | null;
  onRetry?: () => void;
  /** Plot height in px (Figma 200). */
  height?: number;
  children?: React.ReactNode;
  className?: string;
}

/** Legend row (Figma Chart `legend`). */
function ChartLegendRow({ items }: { items: ChartLegendEntry[] }) {
  return (
    <ul className='flex flex-wrap items-center gap-x-4 gap-y-1'>
      {items.map((item, i) => (
        <li key={i} className='type-caption flex items-center gap-1.5 text-muted-foreground'>
          <span aria-hidden className='size-2 shrink-0 rounded-full' style={{ backgroundColor: chartColorVar(item.color) }} />
          {item.label}
        </li>
      ))}
    </ul>
  );
}

/**
 * Card frame for every chart (Figma Chart 14:1031): header, plot slot, legend, and the Empty / Loading /
 * Error states. Plots are rendered by LineChartCard / BarChartCard / DonutChartCard.
 */
export function ChartCard({
  title,
  description,
  actions,
  legend,
  empty,
  emptyTitle,
  emptyText,
  emptyIcon: EmptyIcon = TrendingUp,
  loading,
  error,
  correlationId,
  onRetry,
  height = 200,
  children,
  className,
}: ChartCardProps) {
  const { t } = useTranslation();
  const headingId = React.useId();
  let body: React.ReactNode;
  if (loading) {
    body = (
      <div role='status' aria-busy='true' className='flex items-end gap-3 px-10' style={{ height }}>
        <span className='sr-only'>{t('components.chart.loading')}</span>
        {[45, 60, 35, 80, 55, 95, 70, 50].map((h, i) => (
          <Skeleton key={i} className='flex-1 rounded-sm bg-muted' style={{ height: `${h}%` }} />
        ))}
      </div>
    );
  } else if (error) {
    body = (
      <div className='flex items-center justify-center rounded-lg bg-muted/40' style={{ minHeight: height }}>
        <ErrorState size='inline' type='error' correlationId={correlationId} onRetry={onRetry} />
      </div>
    );
  } else if (empty) {
    body = (
      <div
        role='status'
        className='flex flex-col items-center justify-center gap-1.5 rounded-lg bg-muted px-6 text-center'
        style={{ height }}
      >
        <EmptyIcon aria-hidden className='size-6 text-muted-foreground' />
        <p className='type-body-strong text-foreground'>{emptyTitle ?? t('components.chart.emptyTitle')}</p>
        <p className='type-caption text-muted-foreground'>{emptyText ?? t('components.chart.emptyText')}</p>
      </div>
    );
  } else {
    body = children;
  }

  return (
    <section
      aria-labelledby={headingId}
      data-slot='chart-card'
      className={cn('flex min-w-0 flex-col gap-3 rounded-xl border border-border bg-card p-5 text-card-foreground shadow-xs', className)}
    >
      <div className='flex items-start gap-3'>
        <div className='flex min-w-0 flex-1 flex-col gap-0.5'>
          <h3 id={headingId} className='type-heading-3 text-card-foreground'>
            {title}
          </h3>
          {description && <p className='type-caption text-muted-foreground'>{description}</p>}
        </div>
        {actions && <div className='flex shrink-0 items-center gap-2'>{actions}</div>}
      </div>
      {body}
      {legend && legend.length > 0 && !loading && !error && !empty && <ChartLegendRow items={legend} />}
    </section>
  );
}
ChartCard.displayName = 'ChartCard';
