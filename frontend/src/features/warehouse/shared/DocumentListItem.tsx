import { FileText, type LucideIcon } from 'lucide-react';
import * as React from 'react';

import { cn } from '@/lib/utils';

export interface DocumentListItemProps {
  /** Document number (mono) or name. */
  title: React.ReactNode;
  caption?: React.ReactNode;
  /** Status chip on the right. */
  chip?: React.ReactNode;
  /** Opens the preview (DLG-010). */
  onOpen?: () => void;
  mono?: boolean;
  /** Tile icon; defaults to the file icon. */
  icon?: LucideIcon;
  className?: string;
}

/** Document row of the "Dokumenty" cards (SCR-317, SCR-319): file icon tile, number, caption, chip. */
export function DocumentListItem({
  title,
  caption,
  chip,
  onOpen,
  mono,
  icon: Icon = FileText,
  className,
}: DocumentListItemProps) {
  const body = (
    <>
      <span className='flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground'>
        <Icon aria-hidden className='size-4' />
      </span>
      <span className='flex min-w-0 flex-1 flex-col'>
        <span
          className={cn('truncate text-foreground', mono ? 'type-mono-strong' : 'type-body-strong')}
        >
          {title}
        </span>
        {caption ? (
          <span className='type-caption truncate text-muted-foreground'>{caption}</span>
        ) : null}
      </span>
      {chip ? <span className='shrink-0'>{chip}</span> : null}
    </>
  );
  return (
    <li
      className={cn('border-b border-border py-3 first:pt-0 last:border-b-0 last:pb-0', className)}
    >
      {onOpen ? (
        <button
          type='button'
          onClick={onOpen}
          className='flex w-full items-center gap-3 rounded-md text-left hover:bg-muted/60 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring'
        >
          {body}
        </button>
      ) : (
        <div className='flex items-center gap-3'>{body}</div>
      )}
    </li>
  );
}
