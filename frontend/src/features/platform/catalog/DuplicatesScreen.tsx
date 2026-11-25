import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowUpRight, CircleDot, ListFilter, X } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useDismissPairMutation,
  useDuplicatePairsQuery,
} from '@/api/platform/catalog-admin-queries';
import type { DuplicatePair } from '@/api/platform/catalog-admin-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, NumberCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { ListPage } from '@/patterns';

import { formatScore } from './common';

/** URL state of SCR-703 (FilterBar "Stan w URL"). */
export interface DuplicatesSearch {
  q?: string;
  category?: string;
  /** Score band: `high` 0,80–0,90, `low` 0,70–0,80. */
  score?: 'high' | 'low';
  /** Detected within the last N days. */
  age?: '7' | '30';
  view?: 'pending';
  scenario?: string;
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);
export const parseDuplicatesSearch = (s: Record<string, unknown>): DuplicatesSearch => ({
  q: str(s.q),
  category: str(s.category),
  score: s.score === 'high' || s.score === 'low' ? s.score : undefined,
  age: s.age === '7' || s.age === '30' ? s.age : undefined,
  view: s.view === 'pending' ? 'pending' : undefined,
  scenario: str(s.scenario),
});

const DAY = 24 * 3600 * 1000;

export function filterPairs(pairs: DuplicatePair[], search: DuplicatesSearch, now = Date.now()): DuplicatePair[] {
  const q = search.q?.trim().toLowerCase();
  return pairs
    .filter((p) => {
      if (q && ![p.a.name, p.b.name, p.a.gtin, p.b.gtin].some((v) => v.toLowerCase().includes(q))) return false;
      if (search.category && p.a.categoryName !== search.category) return false;
      if (search.score === 'high' && p.score < 0.8) return false;
      if (search.score === 'low' && p.score >= 0.8) return false;
      if (search.age && now - new Date(p.detectedAt).getTime() > Number(search.age) * DAY) return false;
      if (search.view === 'pending' && p.status !== 'PENDING') return false;
      return true;
    })
    .sort((a, b) => b.score - a.score);
}

const column = createColumnHelper<DuplicatePair>();

/** SCR-703 Kandydaci na duplikaty (Figma 110:7317): pairs with score 0,70–0,90; E1 "Brak kandydatów". */
export function DuplicatesScreen({ search, onSearch }: { search: DuplicatesSearch; onSearch: (patch: Partial<DuplicatesSearch>) => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useDuplicatePairsQuery();
  const dismiss = useDismissPairMutation();

  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const rows = React.useMemo(() => filterPairs(all, search), [all, search]);
  const categories = React.useMemo(() => [...new Set(all.map((p) => p.a.categoryName))].sort(), [all]);
  const filtered = Boolean(search.q || search.category || search.score || search.age || search.view);
  const clearFilters = () => onSearch({ q: undefined, category: undefined, score: undefined, age: undefined, view: undefined });

  const openPair = React.useCallback(
    (pair: DuplicatePair) => void navigate({ to: '/admin/catalog/duplicates/$pairId', params: { pairId: pair.id }, search: {} }),
    [navigate]
  );
  const markDifferent = React.useCallback(
    (pair: DuplicatePair) =>
      dismiss.mutate(pair.id, {
        onSuccess: () => toast.success(t('admin.catalogAdmin.toasts.different'), { description: `${pair.a.name} ≠ ${pair.b.name}` }),
        onError: () => toast.error(t('admin.platform.errors.saveTitle')),
      }),
    [dismiss, t]
  );

  const columns: DataTableColumn<DuplicatePair>[] = React.useMemo(
    () => [
      column.accessor((p) => p.a.name, {
        id: 'a',
        header: t('admin.catalogAdmin.duplicates.columns.a'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title' },
      }),
      column.accessor((p) => p.b.name, {
        id: 'b',
        header: t('admin.catalogAdmin.duplicates.columns.b'),
        cell: (info) => <TextCell>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'subtitle' },
      }),
      column.accessor('score', {
        header: t('admin.catalogAdmin.duplicates.columns.score'),
        cell: (info) => <NumberCell>{formatScore(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '88px' },
      }),
      column.display({
        id: 'offers',
        header: t('admin.catalogAdmin.duplicates.columns.offers'),
        cell: (info) => (
          <NumberCell>
            {t('admin.catalogAdmin.duplicates.offersValue', { a: info.row.original.a.offers.length, b: info.row.original.b.offers.length })}
          </NumberCell>
        ),
        enableSorting: false,
        meta: { type: 'number', width: '96px', label: t('admin.catalogAdmin.duplicates.columns.offers') },
      }),
      column.accessor('status', {
        header: t('admin.catalogAdmin.duplicates.columns.status'),
        cell: (info) => <StatusChip machine='duplicatePair' status={info.getValue()} />,
        enableSorting: false,
        meta: { type: 'status', width: '128px', mobile: 'trailing' },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell
            actions={[
              { label: t('admin.catalogAdmin.duplicates.open'), icon: ArrowUpRight, onSelect: () => openPair(info.row.original) },
              {
                label: t('admin.catalogAdmin.merge.different'),
                icon: X,
                disabled: info.row.original.status !== 'PENDING',
                onSelect: () => markDifferent(info.row.original),
              },
            ]}
          />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [markDifferent, openPair, t]
  );

  const facetLabel = (label: string) => (o: { label: React.ReactNode } | undefined) => (o ? `${label}: ${String(o.label)}` : label);

  return (
    <ListPage
      header={{ title: t('admin.catalogAdmin.duplicates.title'), subtitle: t('admin.catalogAdmin.duplicates.subtitle') }}
      table={{
        label: t('admin.catalogAdmin.duplicates.tableLabel'),
        columns,
        data: rows,
        getRowId: (p) => p.id,
        loading: query.isLoading,
        error: query.isError ? { title: t('admin.catalogAdmin.duplicates.loadError'), onRetry: () => void query.refetch() } : null,
        onRowClick: openPair,
        empty: filtered ? (
          <EmptyState
            size='inline'
            title={t('admin.catalogAdmin.empty.filteredTitle')}
            description={t('admin.catalogAdmin.empty.filteredDescription')}
            actions={
              <Button variant='outline' size='sm' onClick={clearFilters}>
                {t('admin.platform.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='page' title={t('admin.catalogAdmin.duplicates.empty.title')} description={t('admin.catalogAdmin.duplicates.empty.description')} />
        ),
        toolbar: (table) => (
          <FilterBar
            search={{
              value: search.q ?? '',
              onChange: (q) => onSearch({ q: q || undefined }),
              placeholder: t('admin.catalogAdmin.duplicates.searchPlaceholder'),
            }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.catalogAdmin.filters.category')}
                  renderTriggerLabel={facetLabel(t('admin.catalogAdmin.filters.category'))}
                  allLabel={t('admin.platform.all')}
                  options={categories.map((c) => ({ value: c, label: c }))}
                  value={search.category ?? ''}
                  onValueChange={(category) => onSearch({ category: category || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.catalogAdmin.filters.score')}
                  renderTriggerLabel={(o) => t('admin.catalogAdmin.filters.scoreValue', { range: o?.label ?? t('admin.catalogAdmin.filters.scoreAll') })}
                  allLabel={t('admin.catalogAdmin.filters.scoreAll')}
                  options={[
                    { value: 'high', label: t('admin.catalogAdmin.filters.scoreHigh') },
                    { value: 'low', label: t('admin.catalogAdmin.filters.scoreLow') },
                  ]}
                  value={search.score ?? ''}
                  onValueChange={(score) => onSearch({ score: (score || undefined) as DuplicatesSearch['score'] })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.catalogAdmin.filters.detected')}
                  renderTriggerLabel={facetLabel(t('admin.catalogAdmin.filters.detected'))}
                  allLabel={t('admin.platform.all')}
                  options={[
                    { value: '7', label: t('admin.catalogAdmin.filters.days', { count: 7 }) },
                    { value: '30', label: t('admin.catalogAdmin.filters.days', { count: 30 }) },
                  ]}
                  value={search.age ?? ''}
                  onValueChange={(age) => onSearch({ age: (age || undefined) as DuplicatesSearch['age'] })}
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('admin.catalogAdmin.filters.view')}
                  renderTriggerLabel={(o) => `${t('admin.catalogAdmin.filters.view')}: ${String(o?.label ?? t('admin.platform.all'))}`}
                  options={[
                    { value: 'all', label: t('admin.platform.all') },
                    { value: 'pending', label: t('status.duplicatePair.PENDING') },
                  ]}
                  value={search.view ?? 'all'}
                  onValueChange={(view) => onSearch({ view: view === 'pending' ? 'pending' : undefined })}
                />
                <DataTableColumnsMenu table={table} />
              </>
            }
          />
        ),
      }}
    />
  );
}
