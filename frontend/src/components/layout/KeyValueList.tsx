import * as React from 'react';

import { cn } from '@/lib/utils';

export interface KeyValueItem {
  /** Stable key (defaults to the index). */
  id?: string;
  label: React.ReactNode;
  value: React.ReactNode;
  /** Plex Mono for document numbers / codes. */
  mono?: boolean;
}

export interface KeyValueListProps extends Omit<React.ComponentProps<'dl'>, 'children'> {
  items: KeyValueItem[];
  /** `default` 28 px rows (summary cards, dialogs), `compact` 24 px. */
  density?: 'default' | 'compact';
}

/**
 * Label → value rows (summary cards, confirmation dialogs): muted label left, strong value right.
 * Semantic `<dl>` so screen readers pair the terms with their values.
 */
export function KeyValueList({
  items,
  density = 'default',
  className,
  ...props
}: KeyValueListProps) {
  return (
    <dl data-slot='key-value-list' className={cn('flex flex-col', className)} {...props}>
      {items.map((item, i) => (
        <div
          key={item.id ?? i}
          className={cn(
            'flex flex-wrap items-baseline justify-between gap-x-4',
            density === 'compact' ? 'py-0.5' : 'py-1'
          )}
        >
          <dt className='type-body text-muted-foreground'>{item.label}</dt>
          <dd
            className={cn(
              'text-right text-foreground',
              item.mono ? 'type-mono' : 'type-body-strong'
            )}
          >
            {item.value}
          </dd>
        </div>
      ))}
    </dl>
  );
}
