import { ChevronDown, CircleDot, type LucideIcon } from 'lucide-react';
import * as React from 'react';

import { Button } from '@/components/ui/button';
import { cn } from '@/lib/utils';

export interface FilterButtonProps extends Omit<React.ComponentProps<typeof Button>, 'children'> {
  /** Facet name ("Status", "Sprzedawca", "Data złożenia"). */
  label: React.ReactNode;
  /** Number of selected values; shown as a counter and marks the button active. */
  selectedCount?: number;
  icon?: LucideIcon;
}

/**
 * Facet trigger in a FilterBar (Figma FilterBar `filter · Status`: outline sm, circle-dot, chevron-down).
 * Use as `asChild` trigger of a Popover/DropdownMenu with the facet options.
 */
export function FilterButton({
  label,
  selectedCount = 0,
  icon: Icon = CircleDot,
  className,
  ...props
}: FilterButtonProps) {
  const active = selectedCount > 0;
  return (
    <Button
      type='button'
      variant='outline'
      size='sm'
      data-active={active || undefined}
      className={cn('bg-background text-sm', active && 'border-primary/40', className)}
      {...props}
    >
      <Icon aria-hidden className='size-4' />
      {label}
      {active && (
        <span className='rounded-full bg-primary px-1.5 text-xs leading-4 font-medium tabular-nums text-primary-foreground'>
          {selectedCount}
        </span>
      )}
      <ChevronDown aria-hidden className='size-4 text-muted-foreground' />
    </Button>
  );
}
FilterButton.displayName = 'FilterButton';
