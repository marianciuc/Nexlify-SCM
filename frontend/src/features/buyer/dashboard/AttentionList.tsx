import { Link, type LinkProps } from '@tanstack/react-router';
import type { LucideIcon } from 'lucide-react';
import * as React from 'react';

export interface AttentionItem {
  id: string;
  icon: LucideIcon;
  title: React.ReactNode;
  description: React.ReactNode;
  /** StatusChip on the right (deadline / state). */
  chip?: React.ReactNode;
  link: LinkProps;
}

/** "Wymaga uwagi" card list (SCR-101): icon tile, title + caption, status chip; each row is a link. */
export function AttentionList({ items, label }: { items: AttentionItem[]; label: string }) {
  return (
    <ul aria-label={label} className='flex flex-col'>
      {items.map((item) => {
        const Icon = item.icon;
        return (
          <li key={item.id} className='border-b border-border last:border-b-0'>
            <Link
              {...item.link}
              className='-mx-2 flex items-center gap-3 rounded-md px-2 py-3 transition-colors hover:bg-muted/60 focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none'
            >
              <span className='flex shrink-0 rounded-md bg-muted p-2 text-muted-foreground'>
                <Icon aria-hidden className='size-4' />
              </span>
              <span className='flex min-w-0 flex-1 flex-col gap-0.5'>
                <span className='type-body-strong truncate text-foreground'>{item.title}</span>
                <span className='type-caption truncate text-muted-foreground'>{item.description}</span>
              </span>
              {item.chip ? <span className='shrink-0'>{item.chip}</span> : null}
            </Link>
          </li>
        );
      })}
    </ul>
  );
}
