import { Inbox, type LucideIcon } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

export type EmptyStateSize = 'page' | 'inline';

export interface EmptyStateProps {
  /** Figma EmptyState `Size`: Page (64 px circle, 480 wide) or Inline (40 px circle, inside tables/cards). */
  size?: EmptyStateSize;
  /** Lucide icon shown in the muted circle. Defaults to Inbox. */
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
          'flex shrink-0 items-center justify-center rounded-full bg-muted text-muted-foreground',
          isPage ? 'size-16' : 'size-10'
        )}
      >
        <Icon className={isPage ? 'size-7' : 'size-5'} />
      </div>
      <p className='type-heading-3 text-foreground'>{title ?? t('components.empty.title')}</p>
      {(description ?? !title) && (
        <p className='type-body text-muted-foreground'>{description ?? t('components.empty.text')}</p>
      )}
      {actions && <div className='flex flex-wrap items-center justify-center gap-2'>{actions}</div>}
    </div>
  );
}
EmptyState.displayName = 'EmptyState';
