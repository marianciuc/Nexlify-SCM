import { CircleAlert, TrendingDown, TrendingUp, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { EMPTY_VALUE } from '@/lib/format';
import { cn } from '@/lib/utils';

export interface KpiDelta {
  /** Already formatted with `formatPercent`/`formatDelta`, e.g. "+12,4 %", "−3,1 p.p.". */
  value: string;
  direction: 'up' | 'down';
  /**
   * Whether the change is good. Defaults to up = positive (success), down = negative (danger);
   * set it for cost-type metrics where a decrease is good.
   */
  positive?: boolean;
}

export interface KpiCardProps {
  /** Label + period, e.g. "Wartość zamówień (30 dni)". */
  label: React.ReactNode;
  /** Formatted value (via lib/format). `null`/`undefined` = Figma State=NoData ("—" + "Za mało danych"). */
  value?: React.ReactNode | null;
  icon?: LucideIcon;
  /** Figma State=Up/Down. */
  delta?: KpiDelta;
  /** Comparison text after the delta, e.g. "vs poprzednie 30 dni". */
  comparison?: React.ReactNode;
  /** NoData explanation, e.g. "Za mało danych (min. 7 dni)". Defaults to "Za mało danych". */
  noDataText?: React.ReactNode;
  /** Figma State=Loading — skeleton. */
  loading?: boolean;
  /** Figma State=Error — message + "Ponów". */
  error?: boolean;
  onRetry?: () => void;
  className?: string;
}

/**
 * Dashboard metric (Figma KpiCard 14:1104): Up / Down / Loading / NoData / Error. Cost metrics must be
 * hidden by the caller for roles without the Cost permission.
 */
export function KpiCard({
  label,
  value,
  icon: Icon,
  delta,
  comparison,
  noDataText,
  loading = false,
  error = false,
  onRetry,
  className,
}: KpiCardProps) {
  const { t } = useTranslation();
  const noData = !loading && !error && (value === null || value === undefined || value === '');
  const state = loading ? 'loading' : error ? 'error' : noData ? 'noData' : delta?.direction ?? 'value';
  const positive = delta ? (delta.positive ?? delta.direction === 'up') : false;
  const DeltaIcon = delta?.direction === 'down' ? TrendingDown : TrendingUp;

  return (
    <div
      data-slot='kpi-card'
      data-state={state}
      aria-busy={loading || undefined}
      className={cn('flex min-w-0 flex-col gap-2 rounded-xl border border-border bg-card p-5 text-card-foreground shadow-xs', className)}
    >
      <div className='flex items-center gap-2'>
        <p className='type-caption-strong min-w-0 flex-1 text-muted-foreground'>{label}</p>
        {Icon && <Icon aria-hidden className='size-4 shrink-0 text-muted-foreground' />}
      </div>

      {loading && (
        <>
          <span className='sr-only'>{t('components.kpi.loading')}</span>
          <Skeleton className='h-7 w-[140px] max-w-full rounded-sm bg-muted' />
          <Skeleton className='h-3 w-[180px] max-w-full rounded-sm bg-muted' />
        </>
      )}

      {error && !loading && (
        <div className='flex flex-col items-start gap-2' role='alert'>
          <p className='type-body flex items-center gap-1.5 text-destructive'>
            <CircleAlert aria-hidden className='size-4 shrink-0' />
            {t('components.kpi.error')}
          </p>
          {onRetry && (
            <Button type='button' variant='ghost' size='sm' onClick={onRetry} className='-ml-3 text-sm text-primary hover:text-primary'>
              {t('components.kpi.retry')}
            </Button>
          )}
        </div>
      )}

      {!loading && !error && (
        <>
          <p className={cn('type-kpi tabular-nums', noData ? 'text-muted-foreground' : 'text-card-foreground')}>
            {noData ? EMPTY_VALUE : value}
          </p>
          {noData ? (
            <p className='type-caption text-muted-foreground'>{noDataText ?? t('components.kpi.noData')}</p>
          ) : (
            (delta ?? comparison) && (
              <p className='type-caption flex flex-wrap items-center gap-1 text-muted-foreground'>
                {delta && (
                  <span
                    className={cn(
                      'type-caption-strong inline-flex items-center gap-1 tabular-nums',
                      positive ? 'text-status-success-fg' : 'text-status-danger-fg'
                    )}
                  >
                    <DeltaIcon aria-hidden className='size-3.5' />
                    {delta.value}
                  </span>
                )}
                {comparison}
              </p>
            )
          )}
        </>
      )}
    </div>
  );
}
KpiCard.displayName = 'KpiCard';
