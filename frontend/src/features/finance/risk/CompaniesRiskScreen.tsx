import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Building2, CircleDot, ListFilter } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useCompanyRiskScoresQuery, type CompanyRiskScore } from '@/api/finance';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import { EMPTY_VALUE, formatDate, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns';

import { BuyerTierBadge, KybRiskBadge } from '../common';

export interface CompaniesSearch {
  q?: string;
  tier?: string;
  kyb?: string;
  /** Score changed within the last N days. */
  change?: '7' | '30';
  /** Saved view: only companies that need attention (tier D or KYB HIGH). */
  view?: 'attention';
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);
export const parseCompaniesSearch = (s: Record<string, unknown>): CompaniesSearch => ({
  q: str(s.q),
  tier: str(s.tier),
  kyb: str(s.kyb),
  change: s.change === '7' || s.change === '30' ? s.change : undefined,
  view: s.view === 'attention' ? 'attention' : undefined,
});

const DAY = 24 * 3600 * 1000;
const column = createColumnHelper<CompanyRiskScore>();

/** SCR-607 Oceny ryzyka firm (Figma 109:2946): buyer tier A–D, KYB LOW/MEDIUM/HIGH, seller S_s, nightly recalculation. */
export function CompaniesRiskScreen({ search, onSearch }: { search: CompaniesSearch; onSearch: (patch: Partial<CompaniesSearch>) => void }) {
  const { t } = useTranslation();
  const query = useCompanyRiskScoresQuery();
  const navigate = useNavigate();
  /** SCR-722 Firma — szczegóły (84 SCR-607.01). */
  const openProfile = React.useCallback(
    (c: CompanyRiskScore) => void navigate({ to: '/admin/companies/$companyId', params: { companyId: c.companyId } }),
    [navigate]
  );
  const all = React.useMemo(() => query.data ?? [], [query.data]);

  const rows = React.useMemo(() => {
    const q = search.q?.trim().toLowerCase();
    const digits = q?.replace(/\D/g, '');
    const since = search.change ? Date.now() - Number(search.change) * DAY : null;
    return all.filter(
      (c) =>
        (!q || c.name.toLowerCase().includes(q) || Boolean(digits && c.nip.includes(digits))) &&
        (!search.tier || c.buyerTier === search.tier) &&
        (!search.kyb || c.kyb === search.kyb) &&
        (!since || new Date(c.updatedAt).getTime() >= since) &&
        (search.view !== 'attention' || c.buyerTier === 'D' || c.kyb === 'HIGH')
    );
  }, [all, search]);

  const columns = React.useMemo<DataTableColumn<CompanyRiskScore>[]>(
    () => [
      column.accessor('name', {
        header: t('finance.risk.companies.columns.company'),
        cell: (info) => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
        enableSorting: false,
        meta: { mobile: 'title', label: t('finance.risk.companies.columns.company') },
      }),
      column.accessor('buyerTier', {
        header: t('finance.risk.companies.columns.tier'),
        cell: (info) => {
          const tier = info.getValue();
          return <StatusCell>{tier ? <BuyerTierBadge tier={tier} short /> : EMPTY_VALUE}</StatusCell>;
        },
        enableSorting: false,
        meta: { type: 'status', width: '90px', mobile: 'trailing', label: t('finance.risk.companies.columns.tier') },
      }),
      column.accessor('kyb', {
        header: t('finance.risk.companies.columns.kyb'),
        cell: (info) => (
          <StatusCell>
            <KybRiskBadge risk={info.getValue()} />
          </StatusCell>
        ),
        enableSorting: false,
        meta: { type: 'status', width: '120px', label: t('finance.risk.companies.columns.kyb') },
      }),
      column.accessor('sellerScore', {
        header: t('finance.risk.companies.columns.sellerScore'),
        cell: (info) => <NumberCell>{info.getValue() === null ? EMPTY_VALUE : formatNumber(info.getValue()!)}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '80px', label: t('finance.risk.companies.columns.sellerScore') },
      }),
      column.display({
        id: 'scoreChange',
        header: t('finance.risk.companies.columns.scoreChange'),
        cell: (info) => {
          const c = info.row.original;
          const text = c.isNew ? t('finance.risk.companies.new') : c.scoreChange ? `${c.scoreChange.from} → ${c.scoreChange.to}` : EMPTY_VALUE;
          return <TextCell className='tabular-nums'>{text}</TextCell>;
        },
        enableSorting: false,
        meta: { width: '130px', label: t('finance.risk.companies.columns.scoreChange') },
      }),
      column.accessor('updatedAt', {
        header: t('finance.risk.companies.columns.updated'),
        cell: (info) => <TextCell>{formatDate(info.getValue())}</TextCell>,
        enableSorting: false,
        meta: { width: '130px', mobile: 'subtitle', label: t('finance.risk.companies.columns.updated') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('finance.common.rowActions')}</span>,
        cell: (info) => (
          <ActionsCell actions={[{ label: t('finance.risk.companies.openProfile'), icon: Building2, onSelect: () => openProfile(info.row.original) }]} />
        ),
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('finance.common.rowActions') },
      }),
    ],
    [openProfile, t]
  );

  const filtered = Boolean(search.q || search.tier || search.kyb || search.change || search.view);
  const facetTrigger = (label: string) => (o: { label: React.ReactNode } | undefined) => (o ? `${label}: ${String(o.label)}` : label);

  return (
    <ListPage
      header={{ title: t('finance.risk.companies.title'), subtitle: t('finance.risk.companies.subtitle') }}
      table={{
        label: t('finance.risk.companies.tableLabel'),
        columns,
        data: rows,
        getRowId: (r) => r.companyId,
        loading: query.isLoading,
        error: query.isError ? { title: t('finance.common.loadError'), onRetry: () => void query.refetch() } : null,
        onRowClick: openProfile,
        empty: filtered ? (
          <EmptyState
            size='inline'
            title={t('finance.common.filteredEmptyTitle')}
            description={t('finance.common.filteredEmptyDescription')}
            actions={
              <Button variant='outline' size='sm' onClick={() => onSearch({ q: undefined, tier: undefined, kyb: undefined, change: undefined, view: undefined })}>
                {t('finance.common.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='page' title={t('finance.risk.companies.empty.title')} />
        ),
        toolbar: (table) => (
          <FilterBar
            search={{ value: search.q ?? '', onChange: (q) => onSearch({ q: q || undefined }), placeholder: t('finance.risk.companies.searchPlaceholder') }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('finance.risk.companies.columns.tier')}
                  renderTriggerLabel={facetTrigger(t('finance.risk.companies.columns.tier'))}
                  allLabel={t('finance.common.all')}
                  options={(['A', 'B', 'C', 'D'] as const).map((tier) => ({ value: tier, label: tier }))}
                  value={search.tier ?? ''}
                  onValueChange={(tier) => onSearch({ tier: tier || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('finance.risk.companies.columns.kyb')}
                  renderTriggerLabel={facetTrigger(t('finance.risk.companies.columns.kyb'))}
                  allLabel={t('finance.common.all')}
                  options={(['LOW', 'MEDIUM', 'HIGH'] as const).map((kyb) => ({ value: kyb, label: t(`finance.kyb.${kyb}`) }))}
                  value={search.kyb ?? ''}
                  onValueChange={(kyb) => onSearch({ kyb: kyb || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('finance.risk.companies.change')}
                  renderTriggerLabel={(o) => (o ? String(o.label) : t('finance.risk.companies.changeAll'))}
                  allLabel={t('finance.risk.companies.changeAll')}
                  options={[
                    { value: '7', label: t('finance.risk.companies.change7') },
                    { value: '30', label: t('finance.risk.companies.change30') },
                  ]}
                  value={search.change ?? ''}
                  onValueChange={(change) => onSearch({ change: change === '7' || change === '30' ? change : undefined })}
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('finance.common.view')}
                  renderTriggerLabel={(o) => `${t('finance.common.view')}: ${String(o?.label ?? t('finance.common.all'))}`}
                  options={[
                    { value: 'all', label: t('finance.common.all') },
                    { value: 'attention', label: t('finance.risk.companies.viewAttention') },
                  ]}
                  value={search.view ?? 'all'}
                  onValueChange={(view) => onSearch({ view: view === 'attention' ? 'attention' : undefined })}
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
