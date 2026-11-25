import { CircleAlert, TrendingDown, TrendingUp, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { CHART_RAL, chartColorVar, type ChartColor } from '@/components/charts/chart-types';
import type { StatusTone } from '@/components/status/status-meta';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { EMPTY_VALUE } from '@/lib/format';
import { cn } from '@/lib/utils';

import { KpiStripContext } from './kpi-strip-context';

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
  /** Accepted for API compatibility; the enamel plate carries no corner icon. */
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
  /**
   * Enamel of the plate's top rule by status tone (e.g. `danger` for overdue). Without it the plate takes the
   * chart enamel of its position in the KpiGrid strip (chart-1…5), with that enamel's RAL code.
   */
  tone?: StatusTone;
  /** RAL code printed beside the label, e.g. "RAL 3020". Defaults to the code of the chosen enamel. */
  ral?: string;
  className?: string;
}

/** Status tone → enamel CSS value + RAL code (the code always travels with the colour). */
const TONE_ENAMEL: Record<StatusTone, { swatch: string; ral?: string }> = {
  neutral: { swatch: 'var(--status-neutral-border)', ral: 'RAL 7016' },
  info: { swatch: 'var(--status-info-border)', ral: 'RAL 5015' },
  progress: { swatch: 'var(--status-progress-border)', ral: 'RAL 4005' },
  warning: { swatch: 'var(--status-warning-border)', ral: 'RAL 1003' },
  success: { swatch: 'var(--status-success-border)', ral: 'RAL 6024' },
  danger: { swatch: 'var(--status-danger-border)', ral: 'RAL 3020' },
  muted: { swatch: 'var(--status-muted-border)' },
};

/**
 * Dashboard metric (Figma KpiCard 14:1104): Up / Down / Loading / NoData / Error. Cost metrics must be
 * hidden by the caller for roles without the Cost permission.
 *
 * An enamel plate: 3 px enamel rule on top, `type-label` caption with its RAL code, the value in tabular mono,
 * a hint line below. Inside a KpiGrid the plates join into one strip (1 px rules between them); standalone it is
 * a single bordered plate.
 */
export function KpiCard({
  label,
  value,
  delta,
  comparison,
  noDataText,
  loading = false,
  error = false,
  onRetry,
  tone,
  ral,
  className,
}: KpiCardProps) {
  const { t } = useTranslation();
  const strip = React.useContext(KpiStripContext);
  const noData = !loading && !error && (value === null || value === undefined || value === '');
  const state = loading ? 'loading' : error ? 'error' : noData ? 'noData' : delta?.direction ?? 'value';
  const positive = delta ? (delta.positive ?? delta.direction === 'up') : false;
  const DeltaIcon = delta?.direction === 'down' ? TrendingDown : TrendingUp;

  const chart = (((strip?.index ?? 0) % 5) + 1) as ChartColor;
  const enamel = tone ? TONE_ENAMEL[tone].swatch : chartColorVar(chart);
  const code = ral ?? (tone ? TONE_ENAMEL[tone].ral : CHART_RAL[chart]);

  return (
    <div
      data-slot='kpi-card'
      data-state={state}
      aria-busy={loading || undefined}
      className={cn(
        'relative flex h-full min-w-0 flex-col gap-1 bg-card px-4 pt-4 pb-3 text-card-foreground',
        strip ? 'rounded-none border-r border-b border-border' : 'overflow-hidden rounded-lg border border-border',
        className
      )}
      style={{ '--kpi-enamel': enamel } as React.CSSProperties}
    >
      <span aria-hidden='true' className='absolute inset-x-0 top-0 h-[3px] bg-[var(--kpi-enamel)]' />
      <div className='flex items-baseline gap-2'>
        <p className='type-label min-w-0 flex-1 text-muted-foreground'>{label}</p>
        {code ? (
          <span data-slot='kpi-code' aria-hidden='true' className='type-label shrink-0 text-muted-foreground/70'>
            {code}
          </span>
        ) : null}
      </div>

      {loading && (
        <>
          <span className='sr-only'>{t('components.kpi.loading')}</span>
          <Skeleton className='h-8 w-[140px] max-w-full rounded-sm bg-muted' />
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
          <p
            className={cn(
              'font-mono text-[1.625rem] leading-8 font-semibold tracking-[-0.02em] [font-variant-numeric:tabular-nums_slashed-zero]',
              noData ? 'text-muted-foreground' : 'text-card-foreground'
            )}
          >
            {noData ? EMPTY_VALUE : value}
          </p>
          {noData ? (
            <p className='type-caption text-muted-foreground'>{noDataText ?? t('components.kpi.noData')}</p>
          ) : (
            (delta?.value || comparison) && (
              <p className='type-caption flex flex-wrap items-center gap-x-1.5 gap-y-0.5 text-muted-foreground'>
                {delta?.value ? (
                  <span
                    className={cn(
                      'type-mono-strong inline-flex items-center gap-1 text-xs',
                      positive ? 'text-status-success-fg' : 'text-status-danger-fg'
                    )}
                  >
                    <DeltaIcon aria-hidden className='size-3.5 shrink-0' />
                    {delta.value}
                  </span>
                ) : null}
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
