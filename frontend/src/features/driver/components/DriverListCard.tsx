import type { LucideIcon } from 'lucide-react';
import * as React from 'react';

import { cn } from '@/lib/utils';

export interface DriverListItem {
  id: string;
  icon: LucideIcon;
  title: React.ReactNode;
  /** Second line (codes in mono via `detailMono`). */
  detail?: React.ReactNode;
  detailMono?: boolean;
  /** Right side: StatusChip / Badge. */
  aside?: React.ReactNode;
  /** Makes the row a ≥ 56 px button (SCR-508 opens the document). */
  onClick?: () => void;
  ariaLabel?: string;
}

/**
 * Card list of the driver screens (Figma SCR-503 scanned units, SCR-508 documents, DLG-502 missing HU):
 * 40 px muted icon tile, title + detail, chip on the right, rows separated by a divider.
 */
export function DriverListCard({
  items,
  label,
  className,
}: {
  items: DriverListItem[];
  label?: string;
  className?: string;
}) {
  return (
    <ul
      aria-label={label}
      className={cn('flex w-full flex-col rounded-lg border border-border bg-card px-4', className)}
    >
      {items.map(item => {
        const Icon = item.icon;
        const body = (
          <>
            <span className='flex size-10 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
              <Icon className='size-4.5' aria-hidden />
            </span>
            <span className='flex min-w-0 flex-1 flex-col text-left'>
              <span className='type-body-lg-strong truncate text-foreground'>{item.title}</span>
              {item.detail ? (
                <span
                  className={cn(
                    'truncate text-muted-foreground',
                    item.detailMono ? 'type-caption font-mono' : 'type-caption'
                  )}
                >
                  {item.detail}
                </span>
              ) : null}
            </span>
            {item.aside ? <span className='shrink-0'>{item.aside}</span> : null}
          </>
        );
        return (
          <li key={item.id} className='border-b border-border last:border-b-0'>
            {item.onClick ? (
              <button
                type='button'
                onClick={item.onClick}
                aria-label={item.ariaLabel}
                className='-mx-2 flex min-h-16 w-[calc(100%+1rem)] cursor-pointer items-center gap-3 rounded-md px-2 py-3 outline-none hover:bg-muted/50 focus-visible:ring-2 focus-visible:ring-ring'
              >
                {body}
              </button>
            ) : (
              <div className='flex min-h-16 items-center gap-3 py-3'>{body}</div>
            )}
          </li>
        );
      })}
    </ul>
  );
}
