import { Search } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { cn } from '@/lib/utils';

import { FilterChip } from './FilterChip';

export interface ActiveFilter {
  id: string;
  /** Already-translated, e.g. "Status: Opłacone, W realizacji". */
  label: string;
  onRemove: () => void;
}

export interface FilterBarSearch {
  value: string;
  /** Called after the debounce (300 ms by default). */
  onChange: (value: string) => void;
  placeholder?: string;
  debounceMs?: number;
}

export interface FilterBarProps {
  /** Search input (280 px on desktop, full width on mobile). */
  search?: FilterBarSearch;
  /** Facet triggers (FilterButton + Popover) — left group. */
  filters?: React.ReactNode;
  /** Right group: saved views, DataTableColumnsMenu. */
  trailing?: React.ReactNode;
  /** Figma State=Active: chips row with × per filter. */
  activeFilters?: ActiveFilter[];
  /** "Wyczyść filtry" — shown when at least one filter is active. */
  onClearAll?: () => void;
  /** Result count shown after the chips ("· 37 wyników"). */
  resultCount?: number;
  className?: string;
}

function useDebounced(search: FilterBarSearch | undefined) {
  const [draft, setDraft] = React.useState(search?.value ?? '');
  const onChangeRef = React.useRef(search?.onChange);
  onChangeRef.current = search?.onChange;
  const external = search?.value ?? '';
  const lastSent = React.useRef(external);

  // External resets (e.g. "Wyczyść filtry") win over the local draft.
  React.useEffect(() => {
    if (external !== lastSent.current) {
      lastSent.current = external;
      setDraft(external);
    }
  }, [external]);

  React.useEffect(() => {
    if (draft === lastSent.current) return;
    const id = window.setTimeout(() => {
      lastSent.current = draft;
      onChangeRef.current?.(draft);
    }, search?.debounceMs ?? 300);
    return () => window.clearTimeout(id);
  }, [draft, search?.debounceMs]);

  return [draft, setDraft] as const;
}

/**
 * List filter bar (Figma FilterBar 17:2833): debounced search, facet filters, saved view / columns on the
 * right; Active state adds removable chips, "Wyczyść filtry" and the result count. URL state is the
 * caller's job (route search params).
 */
export function FilterBar({
  search,
  filters,
  trailing,
  activeFilters = [],
  onClearAll,
  resultCount,
  className,
}: FilterBarProps) {
  const { t } = useTranslation();
  const [draft, setDraft] = useDebounced(search);
  const active = activeFilters.length > 0;

  return (
    <div
      role='search'
      aria-label={t('components.filterBar.label')}
      data-slot='filter-bar'
      data-state={active ? 'active' : 'default'}
      className={cn('flex flex-col gap-3', className)}
    >
      <div className='flex flex-wrap items-center gap-2'>
        {search && (
          <Input
            type='search'
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            placeholder={search.placeholder ?? t('components.filterBar.searchPlaceholder')}
            aria-label={t('components.filterBar.searchLabel')}
            prefix={<Search aria-hidden />}
            containerClassName='w-full sm:w-[280px]'
            className='bg-background'
          />
        )}
        {filters}
        {trailing && <div className='ml-auto flex flex-wrap items-center gap-2'>{trailing}</div>}
      </div>
      {active && (
        <div className='flex flex-wrap items-center gap-2' aria-label={t('components.filterBar.activeFilters')} role='group'>
          {activeFilters.map((filter) => (
            <FilterChip key={filter.id} label={filter.label} onRemove={filter.onRemove} />
          ))}
          {onClearAll && (
            <Button type='button' variant='ghost' size='sm' onClick={onClearAll} className='text-sm text-primary hover:text-primary'>
              {t('components.filterBar.clear')}
            </Button>
          )}
          {resultCount !== undefined && (
            <span className='type-caption text-muted-foreground' aria-live='polite'>
              · {t('components.filterBar.results', { count: resultCount })}
            </span>
          )}
        </div>
      )}
    </div>
  );
}
FilterBar.displayName = 'FilterBar';
