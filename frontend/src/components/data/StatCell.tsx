import type { LucideIcon } from 'lucide-react';
import * as React from 'react';

import { EMPTY_VALUE } from '@/lib/format';
import { cn } from '@/lib/utils';

export type StatTone = 'neutral' | 'info' | 'progress' | 'success' | 'warning' | 'danger';

export interface StatCellProps {
  label: React.ReactNode;
  /** Formatted value; `null`/`undefined` renders "—". */
  value: React.ReactNode | null | undefined;
  /** Secondary line, e.g. "z 24 pojazdów". */
  sublabel?: React.ReactNode;
  icon?: LucideIcon;
  /** Status palette tone for the label/icon accent; `neutral` = plain card. */
  tone?: StatTone;
  className?: string;
}

const TONE: Record<StatTone, string> = {
  neutral: 'border-border bg-card text-muted-foreground',
  info: 'border-status-info-border/45 bg-status-info-bg text-status-info-fg',
  progress: 'border-status-progress-border/45 bg-status-progress-bg text-status-progress-fg',
  success: 'border-status-success-border/45 bg-status-success-bg text-status-success-fg',
  warning: 'border-status-warning-border/45 bg-status-warning-bg text-status-warning-fg',
  danger: 'border-status-danger-border/45 bg-status-danger-bg text-status-danger-fg',
};

/**
 * Compact KPI variant (replaces the local `StatCell` copies in logistics/warehouse routes): small label,
 * value in heading/2 tabular figures, optional sublabel, tinted by status tone.
 */
export function StatCell({ label, value, sublabel, icon: Icon, tone = 'neutral', className }: StatCellProps) {
  const blank = value === null || value === undefined || value === '';
  return (
    <div data-slot='stat-cell' data-tone={tone} className={cn('flex min-w-0 flex-col gap-1 rounded-lg border px-4 py-3', TONE[tone], className)}>
      <div className='flex items-center justify-between gap-2'>
        <span className='type-label min-w-0 truncate'>{label}</span>
        {Icon && <Icon aria-hidden className='size-3.5 shrink-0' />}
      </div>
      <span className='type-heading-2 tabular-nums text-foreground'>{blank ? EMPTY_VALUE : value}</span>
      {sublabel && <span className='type-caption text-muted-foreground'>{sublabel}</span>}
    </div>
  );
}
StatCell.displayName = 'StatCell';
