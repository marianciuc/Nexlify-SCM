import * as React from 'react';

import { KeyValueList, type KeyValueItem } from '@/components/layout/KeyValueList';
import { Separator } from '@/components/ui/separator';
import { cn } from '@/lib/utils';

export interface TotalsListProps {
  /** Component rows (Towar, Dostawa …). */
  rows: KeyValueItem[];
  /** Totals under the divider; the first one is emphasised (Razem netto / Do zapłaty). */
  totals: KeyValueItem[];
  /** Emphasise the first total row (heading/3). */
  emphasizeFirst?: boolean;
  className?: string;
}

/**
 * Summary card body (SCR-104 / SCR-105 / SCR-106 / SCR-108 "Podsumowanie", DLG-101 / DLG-108 totals):
 * rows, a divider, then totals with the main one in heading/3.
 */
export function TotalsList({ rows, totals, emphasizeFirst = true, className }: TotalsListProps) {
  const [first, ...rest] = totals;
  return (
    <div className={cn('flex flex-col gap-2', className)}>
      {rows.length ? <KeyValueList items={rows} /> : null}
      {rows.length && totals.length ? <Separator /> : null}
      {first ? (
        <dl className='flex flex-col'>
          <div className='flex flex-wrap items-baseline justify-between gap-x-4 py-1'>
            <dt className={cn('type-body', emphasizeFirst ? 'type-body-strong text-foreground' : 'text-muted-foreground')}>{first.label}</dt>
            <dd className={cn('text-right tabular-nums', emphasizeFirst ? 'type-heading-3 text-foreground' : 'type-body-strong')}>{first.value}</dd>
          </div>
        </dl>
      ) : null}
      {rest.length ? <KeyValueList items={rest} /> : null}
    </div>
  );
}

/** Plain formatted money for KeyValueList values (tabular figures). */
export function Amount({ children, className }: { children: React.ReactNode; className?: string }) {
  return <span className={cn('tabular-nums', className)}>{children}</span>;
}
