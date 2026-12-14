import type { LucideIcon } from 'lucide-react';
import * as React from 'react';

import {
  DropdownMenu,
  DropdownMenuCheckboxItem,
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

/** Multi-select facet of a FilterBar: FilterButton with a count + checkbox menu (`Status (2)`). */
export function FacetFilter<T extends string = string>({
  label,
  icon,
  options,
  selected,
  onChange,
}: {
  label: React.ReactNode;
  icon?: LucideIcon;
  options: ReadonlyArray<{ value: T; label: React.ReactNode }>;
  selected: ReadonlyArray<T>;
  onChange: (next: T[]) => void;
}) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <FilterButton label={label} icon={icon} selectedCount={selected.length} />
      </DropdownMenuTrigger>
      <DropdownMenuContent align='start' className='min-w-48'>
        {options.map((option) => (
          <DropdownMenuCheckboxItem
            key={option.value}
            checked={selected.includes(option.value)}
            onSelect={(event) => event.preventDefault()}
            onCheckedChange={(checked) =>
              onChange(checked ? [...selected, option.value] : selected.filter((value) => value !== option.value))
            }
          >
            {option.label}
          </DropdownMenuCheckboxItem>
        ))}
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

/** Single-choice menu behind any trigger element (trailing "Widok: Wszystkie" / "Sortuj" controls). */
export function ChoiceMenu<T extends string = string>({
  trigger,
  options,
  value,
  onChange,
  menuLabel,
}: {
  trigger: React.ReactElement;
  options: ReadonlyArray<{ value: T; label: React.ReactNode }>;
  value: T;
  onChange: (value: T) => void;
  /** Accessible name of the menu. */
  menuLabel?: string;
}) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>{trigger}</DropdownMenuTrigger>
      <DropdownMenuContent align='end' className='min-w-48' aria-label={menuLabel}>
        <DropdownMenuRadioGroup value={value} onValueChange={(next) => onChange(next as T)}>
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
