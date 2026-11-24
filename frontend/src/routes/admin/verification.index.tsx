import { createFileRoute, useNavigate } from '@tanstack/react-router';
import { CircleCheck, CircleX, Clock, Columns3, Download, ListFilter } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useKybCasesQuery, useKybStatsQuery, type KybCase } from '@/api/platform';
import { FacetMenu } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import { KYB_STATUS_FILTERS, filterKybCases, kybCsv, parseKybQueueSearch, useKybColumns, type KybQueueSearch } from '@/features/platform/verification/kyb-queue';
import { downloadCsv } from '@/lib/csv';
import { formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns';

/** SCR-711 Weryfikacja firm (KYB) — `/admin/verification`, role VER (vault 82). */
export const Route = createFileRoute('/admin/verification/')({
  validateSearch: (search: Record<string, unknown>): KybQueueSearch => parseKybQueueSearch(search),
  component: KybQueuePage,
  staticData: { crumb: { label: 'admin.nav.verificationCrumb' } },
});

const PAGE_SIZE_DEFAULT = 20;

function KybQueuePage() {
  const { t } = useTranslation();
  const navigate = useNavigate({ from: Route.fullPath });
  const search = Route.useSearch();
  const casesQuery = useKybCasesQuery();
  const statsQuery = useKybStatsQuery();
  const [page, setPage] = React.useState(1);
  const [pageSize, setPageSize] = React.useState(PAGE_SIZE_DEFAULT);

  const setSearch = React.useCallback(
    (patch: Partial<KybQueueSearch>) => {
      setPage(1);
      void navigate({ search: (prev) => ({ ...prev, ...patch }), replace: true });
    },
    [navigate]
  );

  const openCase = React.useCallback(
    (c: KybCase) => void navigate({ to: '/admin/verification/$caseId', params: { caseId: c.id }, search: {} }),
    [navigate]
  );
  const columns = useKybColumns(openCase);

  const all = React.useMemo(() => casesQuery.data ?? [], [casesQuery.data]);
  const rows = React.useMemo(() => filterKybCases(all, search), [all, search]);
  const pageRows = rows.slice((page - 1) * pageSize, page * pageSize);
  const filtered = Boolean(search.q || search.risk || search.status || search.type || search.cap);
  const clearFilters = () => setSearch({ q: undefined, risk: undefined, status: undefined, type: undefined, cap: undefined });
  const stats = statsQuery.data;
  const queueEmpty = casesQuery.isSuccess && all.length === 0;

  const riskOptions = (['LOW', 'MEDIUM', 'HIGH'] as const).map((tier) => ({
    value: tier,
    label: t(`tier.kyb.${tier === 'LOW' ? 'Good' : tier === 'MEDIUM' ? 'Mid' : 'Bad'}`),
  }));
  const statusOptions = KYB_STATUS_FILTERS.map((code) => ({
    value: code,
    label:
      code === 'BLOCKING'
        ? t('admin.verification.status.blockingFlag')
        : code === 'NEEDS_INFO'
          ? t('admin.verification.status.NEEDS_INFO')
          : t(`status.kyb.${code}`),
  }));

  return (
    <ListPage
      header={{
        title: t('admin.verification.title'),
        subtitle: t('admin.verification.subtitle'),
        actions: (
          <Button
            variant='outline'
            disabled={rows.length === 0}
            onClick={() => {
              const { header, rows: csvRows } = kybCsv(t, rows);
              downloadCsv(t('admin.verification.csvFile'), header, csvRows);
            }}
          >
            <Download aria-hidden />
            {t('admin.platform.exportCsv')}
          </Button>
        ),
      }}
      above={
        queueEmpty ? null : (
          <KpiGrid label={t('admin.verification.kpi.label')}>
            <KpiCard
              label={t('admin.verification.kpi.pending')}
              icon={Clock}
              loading={statsQuery.isLoading}
              error={statsQuery.isError}
              onRetry={() => void statsQuery.refetch()}
              value={stats ? formatNumber(stats.pending) : null}
              delta={{ value: '', direction: 'up', positive: true }}
              comparison={stats ? t('admin.verification.kpi.pendingUrgent', { count: stats.pendingUrgent }) : null}
            />
            <KpiCard
              label={t('admin.verification.kpi.verified')}
              icon={CircleCheck}
              loading={statsQuery.isLoading}
              error={statsQuery.isError}
              onRetry={() => void statsQuery.refetch()}
              value={stats ? formatNumber(stats.verified7d) : null}
              delta={stats ? { value: `+${formatNumber(stats.verifiedDeltaPct)} %`, direction: 'up' } : undefined}
              comparison={t('admin.verification.kpi.vsLastWeek')}
            />
            <KpiCard
              label={t('admin.verification.kpi.rejected')}
              icon={CircleX}
              loading={statsQuery.isLoading}
              error={statsQuery.isError}
              onRetry={() => void statsQuery.refetch()}
              value={stats ? formatNumber(stats.rejected7d) : null}
              delta={stats ? { value: `−${formatNumber(Math.abs(stats.rejectedDelta))}`, direction: 'down' } : undefined}
              comparison={t('admin.verification.kpi.vsLastWeek')}
            />
            <KpiCard
              label={t('admin.verification.kpi.median')}
              icon={Clock}
              loading={statsQuery.isLoading}
              error={statsQuery.isError}
              onRetry={() => void statsQuery.refetch()}
              value={
                stats
                  ? t('admin.platform.duration', { hours: Math.floor(stats.medianMinutes / 60), minutes: stats.medianMinutes % 60 })
                  : null
              }
              delta={stats ? { value: `−${formatNumber(Math.abs(stats.medianDeltaPct))} %`, direction: 'up', positive: true } : undefined}
              comparison={t('admin.verification.kpi.medianNote')}
            />
          </KpiGrid>
        )
      }
      filters={{
        search: {
          value: search.q ?? '',
          onChange: (q) => setSearch({ q: q || undefined }),
          placeholder: t('admin.verification.filters.searchPlaceholder'),
        },
        filters: (
          <>
            <FacetMenu
              label={t('admin.verification.filters.risk')}
              renderTriggerLabel={(o) => (o ? `${t('admin.verification.filters.risk')}: ${String(o.label)}` : t('admin.verification.filters.riskAll'))}
              allLabel={t('admin.platform.all')}
              options={riskOptions}
              value={search.risk ?? ''}
              onValueChange={(risk) => setSearch({ risk: risk || undefined })}
            />
            <FacetMenu
              label={t('admin.verification.filters.status')}
              allLabel={t('admin.platform.all')}
              options={statusOptions}
              value={search.status ?? ''}
              onValueChange={(status) => setSearch({ status: status || undefined })}
            />
            <FacetMenu
              label={t('admin.verification.filters.type')}
              allLabel={t('admin.platform.all')}
              options={(['INITIAL', 'REVERIFICATION'] as const).map((type) => ({ value: type, label: t(`admin.verification.type.${type}`) }))}
              value={search.type ?? ''}
              onValueChange={(type) => setSearch({ type: type || undefined })}
            />
          </>
        ),
        trailing: (
          <>
            <FacetMenu
              variant='ghost'
              align='end'
              icon={ListFilter}
              label={t('admin.verification.filters.capabilities')}
              allLabel={t('admin.platform.all')}
              options={(['BUY', 'SELL'] as const).map((cap) => ({ value: cap, label: t(`admin.verification.capability.${cap}`) }))}
              value={search.cap ?? ''}
              onValueChange={(cap) => setSearch({ cap: cap || undefined })}
            />
            <FacetMenu
              align='end'
              icon={Columns3}
              label={t('admin.verification.filters.sortBy')}
              renderTriggerLabel={(o) => o?.label}
              options={[
                { value: 'sla', label: t('admin.verification.filters.sortSla') },
                { value: 'submitted', label: t('admin.verification.filters.sortSubmitted') },
              ]}
              value={search.sort ?? 'sla'}
              onValueChange={(sort) => setSearch({ sort: sort === 'submitted' ? 'submitted' : undefined })}
            />
          </>
        ),
      }}
      table={{
        label: t('admin.verification.tableLabel'),
        columns,
        data: pageRows,
        getRowId: (row) => row.id,
        loading: casesQuery.isLoading,
        error: casesQuery.isError ? { title: t('admin.verification.loadError'), onRetry: () => void casesQuery.refetch() } : null,
        onRowClick: openCase,
        empty: filtered ? (
          <EmptyState
            size='inline'
            title={t('admin.verification.empty.filteredTitle')}
            description={t('admin.verification.empty.filteredDescription')}
            actions={
              <Button variant='outline' size='sm' onClick={clearFilters}>
                {t('admin.platform.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState size='page' title={t('admin.verification.empty.title')} description={t('admin.verification.empty.description')} />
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
              itemLabel: t('admin.verification.itemLabel'),
            }
          : undefined
      }
    />
  );
}
