import * as React from 'react';

import { cn } from '@/lib/utils';

/** One block of the product card (SCR-A02): a titled card, `data-testid="block-{id}"`. */
export function Block({ id, title, description, actions, children, className }: { id: string; title: React.ReactNode; description?: React.ReactNode; actions?: React.ReactNode; children: React.ReactNode; className?: string }) {
  const headingId = React.useId();
  return (
    <section aria-labelledby={headingId} data-testid={`block-${id}`} className={cn('flex min-w-0 flex-col gap-3 rounded-lg border border-border bg-card p-4 text-card-foreground', className)}>
      <div className='flex items-start gap-3'>
        <div className='flex min-w-0 flex-1 flex-col gap-0.5'>
          <h2 id={headingId} className='type-heading-3'>
            {title}
          </h2>
          {description ? <p className='type-caption text-muted-foreground'>{description}</p> : null}
        </div>
        {actions ? <div className='flex shrink-0 items-center gap-2'>{actions}</div> : null}
      </div>
      {children}
    </section>
  );
}

/** A caption line under a number: smaller, muted, wraps. */
export function Caption({ children, className, ...rest }: React.HTMLAttributes<HTMLParagraphElement>) {
  return (
    <p className={cn('type-caption text-muted-foreground', className)} {...rest}>
      {children}
    </p>
  );
}

/** A labelled number (value on top, label and its formula under it). */
export function Stat({ label, value, note, testId }: { label: React.ReactNode; value: React.ReactNode; note?: React.ReactNode; testId?: string }) {
  return (
    <div className='flex min-w-0 flex-col gap-0.5 rounded-md border border-border bg-background px-3 py-2' data-testid={testId}>
      <span className='type-caption text-muted-foreground'>{label}</span>
      <span className='type-heading-3 tabular-nums'>{value}</span>
      {note ? <span className='type-caption text-muted-foreground'>{note}</span> : null}
    </div>
  );
}
