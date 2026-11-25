import { ToggleGroup as ToggleGroupPrimitive } from 'radix-ui';
import * as React from 'react';

import { cn } from '@/lib/utils';

export interface SegmentedFilterOption<TValue extends string> {
  value: TValue;
  /** Already-translated label. */
  label: React.ReactNode;
  /** Item count shown in the badge (omit to hide). */
  count?: number;
  disabled?: boolean;
}

export interface SegmentedFilterProps<TValue extends string> {
  options: SegmentedFilterOption<TValue>[];
  value: TValue;
  onValueChange: (value: TValue) => void;
  /** Accessible name of the group, e.g. "Filtruj według statusu". */
  label: string;
  className?: string;
}

/**
 * Single-choice quick filter with counts (the status chip row duplicated across list routes). Visual =
 * Figma Tabs Style=Pill + Tabs/Item count; semantics = radix ToggleGroup (roving focus, aria-pressed).
 * Scrolls horizontally on narrow screens.
 */
export function SegmentedFilter<TValue extends string>({
  options,
  value,
  onValueChange,
  label,
  className,
}: SegmentedFilterProps<TValue>) {
  return (
    <ToggleGroupPrimitive.Root
      type='single'
      value={value}
      onValueChange={(next) => {
        // Radix allows deselecting the active item — a filter always has one value.
        if (next) onValueChange(next as TValue);
      }}
      aria-label={label}
      data-slot='segmented-filter'
      className={cn(
        'inline-flex w-fit max-w-full items-stretch overflow-x-auto rounded-md border border-border bg-card text-muted-foreground',
        className
      )}
    >
      {options.map((option) => (
        <ToggleGroupPrimitive.Item
          key={option.value}
          value={option.value}
          disabled={option.disabled}
          className={cn(
            'group/segment relative inline-flex h-8 shrink-0 items-center gap-1.5 border-r border-border px-3 text-sm font-medium whitespace-nowrap last:border-r-0',
            'transition-colors duration-[140ms] ease-[var(--ease-out)] hover:bg-accent/40 hover:text-foreground',
            'focus-visible:z-10 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2',
            'disabled:pointer-events-none disabled:opacity-50',
            // Current selection = 2px signal-yellow marker along the bottom edge of the plate.
            'after:pointer-events-none after:absolute after:inset-x-0 after:bottom-0 after:h-0.5 after:bg-transparent after:transition-colors after:duration-200',
            'data-[state=on]:text-foreground data-[state=on]:after:bg-signal'
          )}
        >
          {option.label}
          {option.count !== undefined && (
            <span className='font-mono text-xs leading-4 tabular-nums text-muted-foreground [font-variant-numeric:tabular-nums_slashed-zero] group-data-[state=on]/segment:text-foreground'>
              {option.count}
            </span>
          )}
        </ToggleGroupPrimitive.Item>
      ))}
    </ToggleGroupPrimitive.Root>
  );
}
SegmentedFilter.displayName = 'SegmentedFilter';
