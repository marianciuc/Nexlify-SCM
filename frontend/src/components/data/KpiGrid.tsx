import * as React from 'react';

import { cn } from '@/lib/utils';

import { KpiStripContext } from './kpi-strip-context';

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

/** Children with fragments unwrapped and empty slots (`false`, `null`) dropped, so each plate gets its index. */
function plates(children: React.ReactNode): React.ReactNode[] {
  return React.Children.toArray(children).flatMap(child =>
    React.isValidElement<{ children?: React.ReactNode }>(child) && child.type === React.Fragment
      ? plates(child.props.children)
      : [child]
  );
}

/**
 * One joined enamel strip of KpiCards (same family as OrderChainStrip): plates joined by 1 px rules inside a single
 * bordered container, each plate with its own enamel rule on top. 1 column on mobile, 2 on tablet, `columns` on
 * desktop. Each plate draws its right + bottom rule; the grid overhangs the frame by 1 px so the outer ones clip.
 */
export function KpiGrid({ children, columns = 4, label, className }: KpiGridProps) {
  const items = plates(children);
  return (
    <div
      data-slot='kpi-grid'
      role={label ? 'group' : undefined}
      aria-label={label}
      className={cn('overflow-hidden rounded-lg border border-border bg-card', className)}
    >
      <div className={cn('-mr-px -mb-px grid grid-cols-1', COLS[columns])}>
        {items.map((child, index) => (
          <KpiStripContext.Provider key={React.isValidElement(child) && child.key != null ? child.key : index} value={{ index }}>
            {child}
          </KpiStripContext.Provider>
        ))}
      </div>
    </div>
  );
}
KpiGrid.displayName = 'KpiGrid';
