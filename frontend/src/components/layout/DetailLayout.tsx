import * as React from 'react';

import { cn } from '@/lib/utils';

export interface DetailLayoutProps {
  /** Main column (736 px at the 1120 px content width): alerts, items, documents. */
  children: React.ReactNode;
  /** Side column (360 px): payment, timeline, totals. Below `lg` it stacks under the main column. */
  aside?: React.ReactNode;
  /** Keep the side column in view while the main column scrolls (desktop only). */
  stickyAside?: boolean;
  /** Accessible label of the side column (complementary landmark). */
  asideLabel?: string;
  className?: string;
}

/**
 * Two-column detail split (Figma PAT-03 Detail page, 25:1972): main 736 + 24 gap + aside 360 at 1440;
 * single column below `lg`.
 */
export function DetailLayout({ children, aside, stickyAside, asideLabel, className }: DetailLayoutProps) {
  return (
    <div
      data-slot='detail-layout'
      className={cn(
        'grid grid-cols-1 items-start gap-6',
        aside && 'lg:grid-cols-[minmax(0,1fr)_360px]',
        className
      )}
    >
      <div className='flex min-w-0 flex-col gap-6'>{children}</div>
      {aside && (
        <aside
          aria-label={asideLabel}
          className={cn('flex min-w-0 flex-col gap-6', stickyAside && 'lg:sticky lg:top-6')}
        >
          {aside}
        </aside>
      )}
    </div>
  );
}
DetailLayout.displayName = 'DetailLayout';
