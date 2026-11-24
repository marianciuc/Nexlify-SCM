import { createFileRoute, useNavigate } from '@tanstack/react-router';
import { CircleCheck, Columns3, Copy, Inbox, ListFilter, TriangleAlert } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useModerationQueueQuery, useModerationStatsQuery, type ProductProposal } from '@/api/platform';
import { FacetMenu } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import {
  PROPOSAL_STATUS_FILTERS,
  filterProposals,
  parseModerationSearch,
  useProposalColumns,
  type ModerationSearch,
} from '@/features/platform/moderation/proposal-queue';
import { formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns';

/** SCR-701 Moderacja katalogu — `/admin/catalog/moderation`, role CAT (vault 82). */
export const Route = createFileRoute('/admin/catalog/moderation/')({
  validateSearch: (search: Record<string, unknown>): ModerationSearch => parseModerationSearch(search),
  component: ModerationQueuePage,
  staticData: { crumb: { label: 'admin.nav.moderationCrumb' } },
});

function ModerationQueuePage() {
  const { t } = useTranslation();
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const queue = useModerationQueueQuery();
  const statsQuery = useModerationStatsQuery();
  const [page, setPage] = React.useState(1);
  const [pageSize, setPageSize] = React.useState(20);

  const setSearch = React.useCallback(
    (patch: Partial<ModerationSearch>) => {
      setPage(1);
      void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true });
    },
    [navigate]
  );
  const openProposal = React.useCallback(
    (p: ProductProposal) => void navigate({ to: '/admin/catalog/moderation/$proposalId', params: { proposalId: p.id }, search: {} }),
    [navigate]
  );
  const columns = useProposalColumns(openProposal);

  const all = React.useMemo(() => queue.data ?? [], [queue.data]);
  const rows = React.useMemo(() => filterProposals(all, search), [all, search]);
  const pageRows = rows.slice((page - 1) * pageSize, page * pageSize);
  const filtered = Boolean(search.q || search.status || search.category || search.similarity || search.view);
  const clearFilters = () => setSearch({ q: undefined, status: undefined, category: undefined, similarity: undefined, view: undefined });
  const stats = statsQuery.data;
  const statsProps = { loading: statsQuery.isLoading, error: statsQuery.isError, onRetry: () => void statsQuery.refetch() };
  const categories = [...new Set(all.flatMap((p) => p.categoryPath.slice(0, 1)))].sort();

  return (
    <ListPage
      header={{ title: t('admin.moderation.title'), subtitle: t('admin.moderation.subtitle') }}
      above={
        queue.isSuccess && all.length === 0 ? null : (
          <KpiGrid label={t('admin.moderation.kpi.label')}>
            <KpiCard
              {...statsProps}
              label={t('admin.moderation.kpi.inQueue')}
              icon={Inbox}
              value={stats ? formatNumber(stats.inQueue) : null}
              delta={{ value: '', direction: 'up' }}
              comparison={stats ? t('admin.moderation.kpi.provisionalOnSale', { count: stats.provisionalOnSale }) : null}
            />
            <KpiCard
              {...statsProps}
              label={t('admin.moderation.kpi.duplicates')}
              icon={Copy}
              value={stats ? formatNumber(stats.duplicates) : null}
              delta={{ value: '', direction: 'down' }}
              comparison={t('admin.moderation.kpi.duplicatesNote')}
            />
            <KpiCard
              {...statsProps}
              label={t('admin.moderation.kpi.overdue')}
              icon={TriangleAlert}
              value={stats ? formatNumber(stats.overdue) : null}
              delta={{ value: '', direction: 'down' }}
              comparison={t('admin.moderation.kpi.overdueNote')}
            />
            <KpiCard
              {...statsProps}
              label={t('admin.moderation.kpi.approved')}
              icon={CircleCheck}
              value={stats ? formatNumber(stats.approved7d) : null}
              delta={{ value: '', direction: 'up' }}
              comparison={stats ? t('admin.moderation.kpi.linkedNote', { count: stats.linked7d }) : null}
            />
          </KpiGrid>
        )
      }
      filters={{
        search: {
          value: search.q ?? '',
          onChange: (q) => setSearch({ q: q || undefined }),
          placeholder: t('admin.moderation.filters.searchPlaceholder'),
        },
        filters: (
          <>
            <FacetMenu
              label={t('admin.moderation.filters.status')}
              allLabel={t('admin.platform.all')}
              options={PROPOSAL_STATUS_FILTERS.map((code) => ({ value: code, label: t(`status.productProposal.${code}`) }))}
              value={search.status ?? ''}
              onValueChange={(status) => setSearch({ status: status || undefined })}
            />
            <FacetMenu
              label={t('admin.moderation.filters.category')}
              allLabel={t('admin.platform.all')}
              options={categories.map((c) => ({ value: c, label: c }))}
              value={search.category ?? ''}
              onValueChange={(category) => setSearch({ category: category || undefined })}
            />
            <FacetMenu
              label={t('admin.moderation.filters.similarity')}
              allLabel={t('admin.platform.all')}
              options={(['high', 'mid', 'low'] as const).map((band) => ({
                value: band,
                label: t(`admin.moderation.filters.similarityOption.${band}`),
              }))}
              value={search.similarity ?? ''}
              onValueChange={(similarity) => setSearch({ similarity: (similarity || undefined) as ModerationSearch['similarity'] })}
            />
          </>
        ),
        trailing: (
          <>
            <FacetMenu
              variant='ghost'
              align='end'
              icon={ListFilter}
              label={t('admin.moderation.filters.view')}
              renderTriggerLabel={(o) =>
                o?.value === 'open' ? t('admin.moderation.filters.viewOpen') : t('admin.moderation.filters.viewAll')
              }
              options={[
                { value: 'all', label: t('admin.moderation.filters.viewOptionAll') },
                { value: 'open', label: t('admin.moderation.filters.viewOptionOpen') },
              ]}
              value={search.view ?? 'all'}
              onValueChange={(view) => setSearch({ view: view === 'open' ? 'open' : undefined })}
            />
            <FacetMenu
              align='end'
              icon={Columns3}
              label={t('admin.moderation.filters.sortBy')}
              renderTriggerLabel={(o) => o?.label}
              options={[
                { value: 'sla', label: t('admin.moderation.filters.sortSla') },
                { value: 'submitted', label: t('admin.moderation.filters.sortSubmitted') },
              ]}
              value={search.sort ?? 'sla'}
              onValueChange={(sort) => setSearch({ sort: sort === 'submitted' ? 'submitted' : undefined })}
            />
          </>
        ),
      }}
      table={{
        label: t('admin.moderation.tableLabel'),
        columns,
        data: pageRows,
        getRowId: (row) => row.id,
        loading: queue.isLoading,
        error: queue.isError ? { title: t('admin.moderation.loadError'), onRetry: () => void queue.refetch() } : null,
        onRowClick: openProposal,
        empty: filtered ? (
          <EmptyState
            size='inline'
            title={t('admin.moderation.empty.filteredTitle')}
            description={t('admin.moderation.empty.filteredDescription')}
            actions={
              <Button variant='outline' size='sm' onClick={clearFilters}>
                {t('admin.platform.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='page' title={t('admin.moderation.empty.title')} description={t('admin.moderation.empty.description')} />
        ),
      }}
      pagination={
        rows.length > 0
          ? {
              page,
              pageSize,
              total: rows.length,
              onPageChange: setPage,
              onPageSizeChange: (size) => {
                setPageSize(size);
                setPage(1);
              },
              itemLabel: t('admin.moderation.itemLabel'),
            }
          : undefined
      }
    />
  );
}
