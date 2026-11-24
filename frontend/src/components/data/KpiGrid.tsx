import * as React from 'react';

import { cn } from '@/lib/utils';

export interface KpiGridProps {
  children: React.ReactNode;
  /** Columns on desktop (PAT-05 dashboard: 4 × 262 px at 1120). */
  columns?: 2 | 3 | 4;
  /** Accessible name of the metrics group, e.g. "Wskaźniki". */
  label?: string;
  className?: string;
}

const COLS: Record<NonNullable<KpiGridProps['columns']>, string> = {
  2: 'sm:grid-cols-2',
  3: 'sm:grid-cols-2 lg:grid-cols-3',
  4: 'sm:grid-cols-2 lg:grid-cols-4',
};

/** Responsive row of KpiCards: 1 column on mobile, 2 on tablet, `columns` on desktop. */
export function KpiGrid({ children, columns = 4, label, className }: KpiGridProps) {
  return (
    <div
      data-slot='kpi-grid'
      role={label ? 'group' : undefined}
      aria-label={label}
      className={cn('grid grid-cols-1 gap-4 lg:gap-6', COLS[columns], className)}
    >
      {children}
    </div>
  );
}
KpiGrid.displayName = 'KpiGrid';
