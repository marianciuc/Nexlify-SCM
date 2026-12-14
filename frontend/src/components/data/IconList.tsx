import { Link, type LinkProps } from '@tanstack/react-router';
import type { LucideIcon } from 'lucide-react';
import * as React from 'react';

import { cn } from '@/lib/utils';

export interface IconListItemProps {
  icon: LucideIcon;
  title: React.ReactNode;
  /** Muted caption under the title. */
  caption?: React.ReactNode;
  /** Alias of `caption`. */
  description?: React.ReactNode;
  /** Trailing chip / value. */
  trailing?: React.ReactNode;
  /** Router link target — the whole row becomes a link. */
  link?: LinkProps;
  /** Plain path target (same as `link={{ to: href }}`). */
  href?: string;
  /** Single-line title and caption with ellipsis (narrow cards). */
  truncate?: boolean;
  className?: string;
}

/**
 * Card list row: 32 px muted icon tile, title, caption, optional trailing chip
 * (Na skróty, Niski stan, Dokumenty, Historia zmian, Reguły).
 */
export function IconListItem({
  icon: Icon,
  title,
  caption,
  description,
  trailing,
  link,
  href,
  truncate = false,
  className,
}: IconListItemProps) {
  const sub = caption ?? description;
  const body = (
    <>
      <span
        aria-hidden
        className='flex size-8 shrink-0 items-center justify-center rounded-sm border border-border bg-card text-muted-foreground'
      >
        <Icon className='size-4' />
      </span>
      <span className='flex min-w-0 flex-1 flex-col'>
        <span className={cn('type-body-strong text-foreground', truncate && 'truncate')}>
          {title}
        </span>
        {sub ? (
          <span className={cn('type-caption text-muted-foreground', truncate && 'truncate')}>
            {sub}
          </span>
        ) : null}
      </span>
      {trailing ? <span className='shrink-0'>{trailing}</span> : null}
    </>
  );
  const base = cn('flex min-w-0 items-center gap-3 py-3', className);
  const target = link ?? (href ? ({ to: href } as LinkProps) : undefined);
  return (
    <li data-slot='icon-list-item' className='border-b border-border last:border-b-0'>
      {target ? (
        <Link
          {...target}
          className={cn(
            base,
            '-mx-2 rounded-sm px-2 outline-none transition-colors duration-[140ms] hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2'
          )}
        >
          {body}
        </Link>
      ) : (
        <div className={base}>{body}</div>
      )}
    </li>
  );
}

/** `<ul>` of IconListItem rows with an accessible name. */
export function IconList({
  label,
  children,
  className,
}: {
  label?: string;
  children: React.ReactNode;
  className?: string;
}) {
  return (
    <ul aria-label={label} className={cn('flex flex-col', className)}>
      {children}
    </ul>
  );
}
