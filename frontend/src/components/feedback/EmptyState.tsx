import { Inbox, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

export type EmptyStateSize = 'page' | 'inline';

export interface EmptyStateProps {
  /** Figma EmptyState `Size`: Page (48 px swatch tile, 480 wide) or Inline (32 px tile, inside tables/cards). */
  size?: EmptyStateSize;
  /** Lucide icon shown in the outline swatch tile. Defaults to Inbox. */
  icon?: LucideIcon;
  /** What will be here (85 §6). Defaults to a generic "nothing here yet". */
  title?: React.ReactNode;
  /** How to start / what to do. */
  description?: React.ReactNode;
  /** 1–2 buttons. Use Button size="default" for Page, size="sm" for Inline. */
  actions?: React.ReactNode;
  className?: string;
}

/** Empty list / section (Figma EmptyState 11:1006). Filter variant = same layout with "Wyczyść filtry". */
export function EmptyState({
  size = 'page',
  icon: Icon = Inbox,
  title,
  description,
  actions,
  className,
}: EmptyStateProps) {
  const { t } = useTranslation();
  const isPage = size === 'page';
  return (
    <div
      data-slot='empty-state'
      data-size={size}
      role='status'
      className={cn(
        'mx-auto flex w-full flex-col items-center text-center',
        isPage ? 'max-w-[480px] gap-3 px-6 py-12' : 'max-w-[360px] gap-2 px-4 py-6',
        className
      )}
    >
      <div
        aria-hidden
        className={cn(
          'swatch-outline flex shrink-0 items-center justify-center rounded-sm text-muted-foreground [--swatch:var(--status-neutral-border)]',
          isPage ? 'mb-1 size-12' : 'size-8'
        )}
      >
        <Icon className={isPage ? 'size-5' : 'size-4'} />
      </div>
      <p className={cn('text-foreground', isPage ? 'type-heading-3' : 'type-body-strong')}>{title ?? t('components.empty.title')}</p>
      {(description ?? !title) && (
        <p className={cn('text-muted-foreground', isPage ? 'type-body' : 'type-caption')}>{description ?? t('components.empty.text')}</p>
      )}
      {actions && <div className='flex flex-wrap items-center justify-center gap-2'>{actions}</div>}
    </div>
  );
}
EmptyState.displayName = 'EmptyState';
