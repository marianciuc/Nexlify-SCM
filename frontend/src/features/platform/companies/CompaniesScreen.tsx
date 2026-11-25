import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Building2, CircleDot, Download, ListFilter } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  companyKybCode,
  isReverificationDueSoon,
  useCompaniesQuery,
  useCompaniesStatsQuery,
} from '@/api/platform/companies-queries';
import type { PlatformCompany } from '@/api/platform/companies-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import { downloadCsv } from '@/lib/csv';
import { EMPTY_VALUE, formatDate, formatNip } from '@/lib/format';
import { ListPage } from '@/patterns';

import { CompanyKybChip, capabilitiesText, companyKybLabel, tierScoreText } from './company-ui';

/** URL state of SCR-721 (FilterBar "Stan w URL"). */
export interface CompaniesListSearch {
  q?: string;
  cap?: string;
  kyb?: string;
  tier?: string;
  /** Saved view: re-verification within 30 days / blocked. */
  view?: 'reverify' | 'blocked';
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);
export const parseCompaniesListSearch = (s: Record<string, unknown>): CompaniesListSearch => ({
  q: str(s.q),
  cap: str(s.cap),
  kyb: str(s.kyb),
  tier: str(s.tier),
  view: s.view === 'reverify' || s.view === 'blocked' ? s.view : undefined,
});

const KYB_FILTERS = ['VERIFIED', 'REVERIFICATION_DUE', 'PENDING', 'BLOCKED'] as const;

const column = createColumnHelper<PlatformCompany>();

function filterCompanies(all: PlatformCompany[], search: CompaniesListSearch) {
  const q = search.q?.trim().toLowerCase();
  const digits = q?.replace(/\D/g, '');
  return all.filter(
    (c) =>
      (!q || c.name.toLowerCase().includes(q) || Boolean(digits && (c.nip.includes(digits) || c.regon?.includes(digits) || c.krs?.includes(digits)))) &&
      (!search.cap || c.capabilities.includes(search.cap as PlatformCompany['capabilities'][number])) &&
      (!search.kyb || companyKybCode(c) === search.kyb) &&
      (!search.tier || c.buyerTier === search.tier) &&
      (search.view !== 'reverify' || (!c.block && isReverificationDueSoon(c))) &&
      (search.view !== 'blocked' || Boolean(c.block))
  );
}

/** SCR-721 Firmy (Figma 111:6876): companies of the platform — capabilities, KYB status, tier · S_s, re-verification. */
export function CompaniesScreen({ search, onSearch }: { search: CompaniesListSearch; onSearch: (patch: Partial<CompaniesListSearch>) => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useCompaniesQuery();
  const stats = useCompaniesStatsQuery().data;
  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const rows = React.useMemo(() => filterCompanies(all, search), [all, search]);

  const openCompany = React.useCallback(
    (c: PlatformCompany) => void navigate({ to: '/admin/companies/$companyId', params: { companyId: c.id } }),
    [navigate]
  );

  const columns = React.useMemo<DataTableColumn<PlatformCompany>[]>(
    () => [
      column.accessor('name', {
        header: t('admin.companies.columns.company'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title', label: t('admin.companies.columns.company') },
      }),
      column.accessor('nip', {
        header: t('admin.companies.columns.nip'),
        cell: (info) => <MonoCell>{formatNip(info.getValue())}</MonoCell>,
        enableSorting: false,
        meta: { type: 'mono', width: '140px', mobile: 'subtitle', label: t('admin.companies.columns.nip') },
      }),
      column.display({
        id: 'capabilities',
        header: t('admin.companies.columns.capabilities'),
        cell: (info) => <TextCell>{capabilitiesText(info.row.original)}</TextCell>,
        enableSorting: false,
        meta: { width: '120px', label: t('admin.companies.columns.capabilities') },
      }),
      column.display({
        id: 'kyb',
        header: t('admin.companies.columns.kyb'),
        cell: (info) => (
          <StatusCell>
            <CompanyKybChip company={info.row.original} />
          </StatusCell>
        ),
        enableSorting: false,
        meta: { type: 'status', width: '170px', mobile: 'trailing', label: t('admin.companies.columns.kyb') },
      }),
      column.display({
        id: 'tier',
        header: t('admin.companies.columns.tier'),
        cell: (info) => <TextCell>{tierScoreText(info.row.original)}</TextCell>,
        enableSorting: false,
        meta: { width: '120px', label: t('admin.companies.columns.tier') },
      }),
      column.accessor('reverifyAt', {
        header: t('admin.companies.columns.reverify'),
        cell: (info) => <TextCell className='tabular-nums'>{info.getValue() && !info.row.original.block ? formatDate(info.getValue()!) : EMPTY_VALUE}</TextCell>,
        enableSorting: false,
        meta: { width: '130px', label: t('admin.companies.columns.reverify') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell actions={[{ label: t('admin.companies.openCompany'), icon: Building2, onSelect: () => openCompany(info.row.original) }]} />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openCompany, t]
  );

  const filtered = Boolean(search.q || search.cap || search.kyb || search.tier || search.view);
  const facetTrigger = (label: string) => (o: { label: React.ReactNode } | undefined) => (o ? `${label}: ${String(o.label)}` : label);

  const exportCsv = () => {
    const header = ['company', 'nip', 'capabilities', 'kyb', 'tier', 'reverify'].map((k) => t(`admin.companies.columns.${k}`));
    downloadCsv(
      t('admin.companies.csvFile'),
      header,
      rows.map((c) => [c.name, formatNip(c.nip), capabilitiesText(c), companyKybLabel(t, companyKybCode(c)), tierScoreText(c), c.reverifyAt ? formatDate(c.reverifyAt) : ''])
    );
  };

  return (
    <ListPage
      header={{
        title: t('admin.companies.title'),
        subtitle: stats ? t('admin.companies.subtitle', { count: stats.total, sellers: stats.sellers, reverify: stats.reverificationDue30d }) : ' ',
        actions: (
          <Button variant='outline' disabled={rows.length === 0} onClick={exportCsv}>
            <Download aria-hidden />
            {t('admin.companies.exportCsv')}
          </Button>
        ),
      }}
      table={{
        label: t('admin.companies.tableLabel'),
        columns,
        data: rows,
        getRowId: (r) => r.id,
        loading: query.isLoading,
        error: query.isError ? { title: t('admin.companies.loadError'), onRetry: () => void query.refetch() } : null,
        onRowClick: openCompany,
        empty: filtered && all.length > 0 ? (
          <EmptyState
            size='inline'
            title={t('admin.companies.empty.filteredTitle')}
            description={t('admin.companies.empty.filteredDescription')}
            actions={
              <Button variant='outline' size='sm' onClick={() => onSearch({ q: undefined, cap: undefined, kyb: undefined, tier: undefined, view: undefined })}>
                {t('admin.platform.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='page' title={t('admin.companies.empty.title')} />
        ),
        toolbar: (table) => (
          <FilterBar
            search={{ value: search.q ?? '', onChange: (q) => onSearch({ q: q || undefined }), placeholder: t('admin.companies.searchPlaceholder') }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.companies.columns.capabilities')}
                  renderTriggerLabel={facetTrigger(t('admin.companies.columns.capabilities'))}
                  allLabel={t('admin.platform.all')}
                  options={(['BUY', 'SELL'] as const).map((cap) => ({ value: cap, label: cap }))}
                  value={search.cap ?? ''}
                  onValueChange={(cap) => onSearch({ cap: cap || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.companies.filters.kyb')}
                  renderTriggerLabel={facetTrigger(t('admin.companies.filters.kyb'))}
                  allLabel={t('admin.platform.all')}
                  options={KYB_FILTERS.map((code) => ({ value: code, label: companyKybLabel(t, code) }))}
                  value={search.kyb ?? ''}
                  onValueChange={(kyb) => onSearch({ kyb: kyb || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.companies.filters.tier')}
                  renderTriggerLabel={facetTrigger(t('admin.companies.filters.tier'))}
                  allLabel={t('admin.platform.all')}
                  options={(['A', 'B', 'C', 'D'] as const).map((tier) => ({ value: tier, label: tier }))}
                  value={search.tier ?? ''}
                  onValueChange={(tier) => onSearch({ tier: tier || undefined })}
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('admin.companies.filters.view')}
                  renderTriggerLabel={(o) => `${t('admin.companies.filters.view')}: ${String(o?.label ?? t('admin.platform.all'))}`}
                  options={[
                    { value: 'all', label: t('admin.platform.all') },
                    { value: 'reverify', label: t('admin.companies.filters.viewReverify') },
                    { value: 'blocked', label: t('admin.companies.filters.viewBlocked') },
                  ]}
                  value={search.view ?? 'all'}
                  onValueChange={(view) => onSearch({ view: view === 'reverify' || view === 'blocked' ? view : undefined })}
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
