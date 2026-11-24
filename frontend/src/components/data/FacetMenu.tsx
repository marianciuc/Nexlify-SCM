import type { LucideIcon } from 'lucide-react';
import * as React from 'react';

import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';

import { FilterButton } from './FilterButton';

export interface FacetOption {
  value: string;
  label: React.ReactNode;
}

export interface FacetMenuProps {
  /** Facet name ("Status", "Typ wniosku"). */
  label: React.ReactNode;
  options: ReadonlyArray<FacetOption>;
  /** Selected value; `''` = all. */
  value: string;
  onValueChange: (value: string) => void;
  /** Label of the "all" option (e.g. "Wszystkie"). Omit to hide it (required choice, e.g. sorting). */
  allLabel?: React.ReactNode;
  /** Trigger text when a value is selected; defaults to `label: option label`. */
  renderTriggerLabel?: (option: FacetOption | undefined) => React.ReactNode;
  icon?: LucideIcon;
  /** `ghost` for the right-hand "Widok" / "Sortuj" triggers of the Figma FilterBar. */
  variant?: 'outline' | 'ghost';
  align?: 'start' | 'end';
}

/**
 * Single-select facet of a FilterBar: FilterButton trigger + radio menu (Figma FilterBar `filter · Status`).
 * The trigger shows the current choice ("Ryzyko: wszystkie" → "Ryzyko: Niskie ryzyko") and counts as active
 * when a value is selected. URL state stays with the caller.
 */
export function FacetMenu({
  label,
  options,
  value,
  onValueChange,
  allLabel,
  renderTriggerLabel,
  icon,
  variant = 'outline',
  align = 'start',
}: FacetMenuProps) {
  const selected = options.find((o) => o.value === value);
  const triggerLabel = renderTriggerLabel
    ? renderTriggerLabel(selected)
    : selected
      ? (
          <>
            {label}: {selected.label}
          </>
        )
      : label;
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <FilterButton
          label={triggerLabel}
          icon={icon}
          data-active={(allLabel !== undefined && Boolean(selected)) || undefined}
          className={variant === 'ghost' ? 'border-transparent bg-transparent shadow-none dark:border-transparent dark:bg-transparent' : undefined}
        />
      </DropdownMenuTrigger>
      <DropdownMenuContent align={align} className='min-w-48'>
        <DropdownMenuRadioGroup value={value} onValueChange={onValueChange}>
          {allLabel !== undefined ? <DropdownMenuRadioItem value=''>{allLabel}</DropdownMenuRadioItem> : null}
          {options.map((option) => (
            <DropdownMenuRadioItem key={option.value} value={option.value}>
              {option.label}
            </DropdownMenuRadioItem>
          ))}
        </DropdownMenuRadioGroup>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}
FacetMenu.displayName = 'FacetMenu';
