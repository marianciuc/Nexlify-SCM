import { X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { cn } from '@/lib/utils';

export interface FilterChipProps {
  /** Already-translated text, e.g. "Status: Opłacone, W realizacji". */
  label: string;
  onRemove: () => void;
  className?: string;
}

/** Active filter chip with × (Figma FilterBar State=Active, `active-filters`). */
export function FilterChip({ label, onRemove, className }: FilterChipProps) {
  const { t } = useTranslation();
  return (
    <span
      data-slot='filter-chip'
      className={cn(
        'type-caption-strong inline-flex max-w-full items-center gap-1.5 rounded-full bg-secondary py-0.5 pr-1 pl-2.5 text-secondary-foreground',
        className
      )}
    >
      <span className='truncate'>{label}</span>
      <button
        type='button'
        onClick={onRemove}
        aria-label={t('components.filterBar.removeFilter', { label })}
        className='inline-flex size-5 shrink-0 items-center justify-center rounded-full text-muted-foreground transition-colors hover:bg-background hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring'
      >
        <X aria-hidden className='size-3' />
      </button>
    </span>
  );
}
FilterChip.displayName = 'FilterChip';
