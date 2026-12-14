import { Link } from '@tanstack/react-router';
import { ArrowRight } from 'lucide-react';
import * as React from 'react';

import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { formatNumber } from '@/lib/format';
import { cn } from '@/lib/utils';

export interface QueueCardProps {
  title: React.ReactNode;
  /** Open items in the queue; `null` while loading / on error. */
  count: number | null;
  /** One-line context under the count (e.g. "1 po SLA 24 godz."). */
  note?: React.ReactNode;
  /** Queue route ([A:SCR-700.01…04]). */
  to: string;
  linkLabel: React.ReactNode;
  loading?: boolean;
  error?: boolean;
  errorText?: React.ReactNode;
  className?: string;
}

/** SCR-700 queue card: title, open count, context line and "→ <queue>" outline link (Figma Card on page 07). */
export function QueueCard({ title, count, note, to, linkLabel, loading, error, errorText, className }: QueueCardProps) {
  return (
    <section
      data-slot='queue-card'
      className={cn('flex min-w-0 flex-col items-start gap-3 rounded-lg border border-border bg-card p-5 text-card-foreground', className)}
    >
      <h2 className='type-heading-3'>{title}</h2>
      {loading ? (
        <>
          <Skeleton className='h-8 w-12' />
          <Skeleton className='h-4 w-32' />
        </>
      ) : (
        <>
          <p className='type-heading-1 tabular-nums'>{error || count === null ? '—' : formatNumber(count)}</p>
          <p className='type-caption text-muted-foreground'>{error ? errorText : note}</p>
        </>
      )}
      <Button asChild variant='outline' className='mt-1'>
        <Link to={to}>
          <ArrowRight aria-hidden />
          {linkLabel}
        </Link>
      </Button>
    </section>
  );
}
