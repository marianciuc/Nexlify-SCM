import * as React from 'react';

import { cn } from '@/lib/utils';

export interface KeyValueItem {
  /** Stable key (defaults to the index). */
  id?: string;
  /** Alias of `id` (older call sites). */
  key?: string;
  label: React.ReactNode;
  value: React.ReactNode;
  /** JetBrains Mono for document numbers / codes. */
  mono?: boolean;
  /** Draws a divider above the row (Figma groups in "Warunki", "Marża"). */
  separated?: boolean;
  /** Total row: value in heading/3. */
  total?: boolean;
}

export interface KeyValueListProps extends Omit<React.ComponentProps<'dl'>, 'children'> {
  items: KeyValueItem[];
  /**
   * `default` 28 px rows (summary cards, dialogs), `compact` 24 px, `flush` rows 8 px apart without row padding
   * (Sprzedaż summary cards, logistics dialogs).
   */
  density?: 'default' | 'compact' | 'flush';
  /** `card` wraps the list in a bordered card (Figma "card · kv", driver screens). */
  variant?: 'plain' | 'card';
  /** Extra classes for every value cell. */
  valueClassName?: string;
}

const ROW_CLASS = {
  default: 'flex-wrap gap-x-4 py-1',
  compact: 'flex-wrap gap-x-4 py-0.5',
  flush: 'gap-4',
} as const;

/**
 * Label → value rows (summary cards, confirmation dialogs, driver kv cards): muted label left, strong value right.
 * Semantic `<dl>` so screen readers pair the terms with their values.
 */
export function KeyValueList({
  items,
  density = 'default',
  variant = 'plain',
  valueClassName,
  className,
  ...props
}: KeyValueListProps) {
  return (
    <dl
      data-slot={variant === 'card' ? 'kv-card' : 'key-value-list'}
      className={cn(
        'flex flex-col',
        density === 'flush' && 'gap-2',
        variant === 'card' && 'w-full gap-2 rounded-lg border border-border bg-card px-4 py-3.5',
        className
      )}
      {...props}
    >
      {items.map((item, i) => (
        <div
          key={item.id ?? item.key ?? i}
          className={cn(
            'flex items-baseline justify-between',
            ROW_CLASS[variant === 'card' ? 'flush' : density],
            item.separated && 'mt-1 border-t border-border pt-3'
          )}
        >
          <dt
            className={cn(
              'type-label text-muted-foreground',
              variant === 'card' ? 'min-w-0 flex-1' : 'shrink-0'
            )}
          >
            {item.label}
          </dt>
          <dd
            className={cn(
              'text-right text-foreground',
              item.total
                ? 'type-heading-3 tabular-nums'
                : item.mono
                  ? 'type-mono'
                  : 'type-body',
              'min-w-0 break-words',
              density === 'flush' && 'tabular-nums',
              valueClassName
            )}
          >
            {item.value}
          </dd>
        </div>
      ))}
    </dl>
  );
}
