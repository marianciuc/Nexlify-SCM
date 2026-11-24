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
        'inline-flex w-fit max-w-full items-center gap-0.5 overflow-x-auto rounded-lg bg-muted p-[3px] text-muted-foreground',
        className
      )}
    >
      {options.map((option) => (
        <ToggleGroupPrimitive.Item
          key={option.value}
          value={option.value}
          disabled={option.disabled}
          className={cn(
            'group/segment inline-flex h-8 shrink-0 items-center gap-1.5 rounded-md px-3 text-sm font-medium whitespace-nowrap transition-colors',
            'hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:pointer-events-none disabled:opacity-50',
            'data-[state=on]:bg-background data-[state=on]:text-foreground data-[state=on]:shadow-xs'
          )}
        >
          {option.label}
          {option.count !== undefined && (
            <span className='inline-flex min-w-5 justify-center rounded-full bg-background/60 px-1.5 text-xs leading-4 font-medium tabular-nums text-muted-foreground group-data-[state=on]/segment:bg-primary group-data-[state=on]/segment:text-primary-foreground'>
              {option.count}
            </span>
          )}
        </ToggleGroupPrimitive.Item>
      ))}
    </ToggleGroupPrimitive.Root>
  );
}
SegmentedFilter.displayName = 'SegmentedFilter';
