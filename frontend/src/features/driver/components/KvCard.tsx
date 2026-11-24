import * as React from 'react';

import { cn } from '@/lib/utils';

export interface KvRow {
  key: string;
  label: React.ReactNode;
  value: React.ReactNode;
  /** Document numbers / codes in mono (Figma: DST/… row). */
  mono?: boolean;
}

/** Driver key–value card (Figma "card · kv", SCR-501/504/506/507): muted label left, value right. */
export function KvCard({ rows, className }: { rows: KvRow[]; className?: string }) {
  return (
    <dl
      data-slot='kv-card'
      className={cn(
        'flex w-full flex-col gap-2 rounded-lg border border-border bg-card px-4 py-3.5',
        className
      )}
    >
      {rows.map(row => (
        <div key={row.key} className='flex items-baseline gap-2'>
          <dt className='type-body min-w-0 flex-1 text-muted-foreground'>{row.label}</dt>
          <dd
            className={cn(
              'text-right text-foreground',
              row.mono ? 'type-mono' : 'type-body-strong'
            )}
          >
            {row.value}
          </dd>
        </div>
      ))}
    </dl>
  );
}
