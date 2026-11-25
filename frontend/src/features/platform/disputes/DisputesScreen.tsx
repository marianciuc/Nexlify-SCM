import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { ArrowUpRight, Banknote, CircleDot, Clock, FileDiff, ListFilter, MessageSquareWarning } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { isDisputeOpen, isDisputeOverdue, useDisputeStatsQuery, useDisputesQuery } from '@/api/disputes/queries';
import type { Dispute } from '@/api/disputes/types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar } from '@/components/data/FilterBar';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Button } from '@/components/ui/button';
import { useAuth } from '@/hooks/useAuthContext';
import { EMPTY_VALUE, formatDate, formatMoney, formatNumber, formatTime } from '@/lib/format';
import { ListPage } from '@/patterns';

import { DisputeStatusChip } from './dispute-ui';

export interface DisputesSearch {
  q?: string;
  status?: 'open' | 'overdue' | 'resolved';
  reason?: string;
  sla?: '24h' | 'later';
  view?: 'mine';
}

const str = (v: unknown) => (typeof v === 'string' && v ? v : undefined);
export const parseDisputesSearch = (s: Record<string, unknown>): DisputesSearch => ({
  q: str(s.q),
  status: s.status === 'open' || s.status === 'overdue' || s.status === 'resolved' ? s.status : undefined,
  reason: str(s.reason),
  sla: s.sla === '24h' || s.sla === 'later' ? s.sla : undefined,
  view: s.view === 'mine' ? 'mine' : undefined,
});

const HOUR = 3600 * 1000;
const REASONS = ['damage', 'shortage', 'mismatch', 'other'] as const;
/** "22.11, 14:05" (Figma SCR-723 "Termin SLA"). */
export const shortDateTime = (iso: string) => `${formatDate(iso).slice(0, 5)}, ${formatTime(iso)}`;

const column = createColumnHelper<Dispute>();

function filterDisputes(all: Dispute[], s: DisputesSearch, me: string) {
  const q = s.q?.trim().toLowerCase();
  const now = Date.now();
  return all
    .filter((d) => {
      if (q && ![d.number, d.orderNumber, d.buyer.name, d.seller.name].some((v) => v.toLowerCase().includes(q))) return false;
      if (s.status === 'open' && !isDisputeOpen(d)) return false;
      if (s.status === 'overdue' && !isDisputeOverdue(d, now)) return false;
      if (s.status === 'resolved' && isDisputeOpen(d)) return false;
      if (s.reason && d.reason !== s.reason) return false;
      if (s.sla) {
        if (!isDisputeOpen(d)) return false;
        const left = new Date(d.slaDueAt).getTime() - now;
        if (s.sla === '24h' && left > 24 * HOUR) return false;
        if (s.sla === 'later' && left <= 24 * HOUR) return false;
      }
      if (s.view === 'mine' && d.assignee !== me) return false;
      return true;
    })
    .sort((a, b) => b.number.localeCompare(a.number));
}

/** SCR-723 Spory (Figma 95:7086; E1 132:61401): moderator queue of buyer disputes, SLA 48 h. */
export function DisputesScreen({ search, onSearch }: { search: DisputesSearch; onSearch: (patch: Partial<DisputesSearch>) => void }) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { user } = useAuth();
  const me = user ? `${user.firstName} ${user.lastName}`.trim() : '';
  const query = useDisputesQuery();
  const statsQuery = useDisputeStatsQuery();
  const all = React.useMemo(() => query.data ?? [], [query.data]);
  const rows = React.useMemo(() => filterDisputes(all, search, me), [all, search, me]);
  const stats = statsQuery.data;

  const openDispute = React.useCallback(
    (d: Dispute) => void navigate({ to: '/admin/disputes/$disputeId', params: { disputeId: d.id } }),
    [navigate]
  );

  const columns = React.useMemo<DataTableColumn<Dispute>[]>(
    () => [
      column.accessor('number', {
        header: t('admin.disputes.columns.number'),
        cell: (info) => (
          <TextCell title={`${info.getValue()} · ${info.row.original.orderNumber}`} className='type-mono'>{`${info.getValue()} · ${info.row.original.orderNumber}`}</TextCell>
        ),
        enableSorting: false,
        meta: { width: '176px', mobile: 'title', label: t('admin.disputes.columns.number') },
      }),
      column.display({
        id: 'parties',
        header: t('admin.disputes.columns.parties'),
        cell: (info) => {
          const text = `${info.row.original.buyer.name} ↔ ${info.row.original.seller.name}`;
          return <TextCell title={text}>{text}</TextCell>;
        },
        enableSorting: false,
        meta: { mobile: 'subtitle', label: t('admin.disputes.columns.parties') },
      }),
      column.accessor('reason', {
        header: t('admin.disputes.columns.reason'),
        cell: (info) => <TextCell>{t(`admin.disputes.reason.${info.getValue()}`)}</TextCell>,
        enableSorting: false,
        meta: { width: '110px', label: t('admin.disputes.columns.reason') },
      }),
      column.accessor('claimAmount', {
        header: t('admin.disputes.columns.amount'),
        cell: (info) => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
        enableSorting: false,
        meta: { type: 'number', width: '120px', label: t('admin.disputes.columns.amount') },
      }),
      column.accessor('slaDueAt', {
        header: t('admin.disputes.columns.sla'),
        cell: (info) => (
          <TextCell className='tabular-nums'>{isDisputeOpen(info.row.original) ? shortDateTime(info.getValue()) : EMPTY_VALUE}</TextCell>
        ),
        enableSorting: false,
        meta: { width: '110px', label: t('admin.disputes.columns.sla') },
      }),
      column.display({
        id: 'status',
        header: t('admin.disputes.columns.status'),
        cell: (info) => (
          <StatusCell>
            <DisputeStatusChip dispute={info.row.original} />
          </StatusCell>
        ),
        enableSorting: false,
        meta: { type: 'status', width: '168px', mobile: 'trailing', label: t('admin.disputes.columns.status') },
      }),
      column.display({
        id: 'actions',
        header: () => <span className='sr-only'>{t('components.dataTable.rowActions')}</span>,
        cell: (info) => <ActionsCell actions={[{ label: t('admin.disputes.openDispute'), icon: ArrowUpRight, onSelect: () => openDispute(info.row.original) }]} />,
        enableSorting: false,
        meta: { type: 'actions', width: '56px', mobile: 'hidden', label: t('components.dataTable.rowActions') },
      }),
    ],
    [openDispute, t]
  );

  const filtered = Boolean(search.q || search.status || search.reason || search.sla || search.view);
  const queueEmpty = query.isSuccess && all.length === 0;
  const facetTrigger = (label: string) => (o: { label: React.ReactNode } | undefined) => (o ? `${label}: ${String(o.label)}` : label);
  const kpiCommon = { loading: statsQuery.isLoading, error: statsQuery.isError, onRetry: () => void statsQuery.refetch() };

  return (
    <ListPage
      header={{ title: t('admin.disputes.title'), subtitle: t('admin.disputes.subtitle') }}
      above={
        queueEmpty ? null : (
          <KpiGrid label={t('admin.disputes.kpi.label')}>
            <KpiCard
              {...kpiCommon}
              label={t('admin.disputes.kpi.open')}
              icon={MessageSquareWarning}
              value={stats ? formatNumber(stats.open) : null}
              comparison={stats ? t('admin.disputes.kpi.openOverdue', { count: stats.overdue }) : null}
            />
            <KpiCard
              {...kpiCommon}
              label={t('admin.disputes.kpi.avgTime')}
              icon={Clock}
              value={stats ? t('admin.disputes.kpi.hours', { count: stats.avgResolutionHours }) : null}
              delta={stats ? { value: t('admin.disputes.kpi.hoursDelta', { value: stats.avgResolutionDeltaHours }), direction: 'down', positive: true } : undefined}
              comparison={t('admin.disputes.kpi.vsLastMonth')}
            />
            <KpiCard
              {...kpiCommon}
              label={t('admin.disputes.kpi.amount')}
              icon={Banknote}
              value={stats ? formatMoney(stats.amountOpen) : null}
              comparison={t('admin.disputes.kpi.amountNote')}
            />
            <KpiCard
              {...kpiCommon}
              label={t('admin.disputes.kpi.credits')}
              icon={FileDiff}
              value={stats ? formatNumber(stats.creditsThisMonth) : null}
              comparison={stats ? t('admin.disputes.kpi.creditsTotal', { amount: formatMoney(stats.creditsAmountThisMonth) }) : null}
            />
          </KpiGrid>
        )
      }
      table={{
        label: t('admin.disputes.tableLabel'),
        columns,
        data: rows,
        getRowId: (r) => r.id,
        loading: query.isLoading,
        error: query.isError ? { title: t('admin.disputes.loadError'), onRetry: () => void query.refetch() } : null,
        onRowClick: openDispute,
        empty:
          filtered && !queueEmpty ? (
            <EmptyState
              size='inline'
              title={t('admin.disputes.empty.filteredTitle')}
              description={t('admin.disputes.empty.filteredDescription')}
              actions={
                <Button variant='outline' size='sm' onClick={() => onSearch({ q: undefined, status: undefined, reason: undefined, sla: undefined, view: undefined })}>
                  {t('admin.platform.clearFilters')}
                </Button>
              }
            />
          ) : (
            <EmptyState size='page' title={t('admin.disputes.empty.title')} />
          ),
        toolbar: (table) => (
          <FilterBar
            search={{ value: search.q ?? '', onChange: (q) => onSearch({ q: q || undefined }), placeholder: t('admin.disputes.searchPlaceholder') }}
            filters={
              <>
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.disputes.filters.status')}
                  renderTriggerLabel={facetTrigger(t('admin.disputes.filters.status'))}
                  allLabel={t('admin.platform.all')}
                  options={(['open', 'overdue', 'resolved'] as const).map((value) => ({ value, label: t(`admin.disputes.filters.status_${value}`) }))}
                  value={search.status ?? ''}
                  onValueChange={(status) => onSearch({ status: (status || undefined) as DisputesSearch['status'] })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.disputes.filters.reason')}
                  renderTriggerLabel={facetTrigger(t('admin.disputes.filters.reason'))}
                  allLabel={t('admin.platform.all')}
                  options={REASONS.map((value) => ({ value, label: t(`admin.disputes.reason.${value}`) }))}
                  value={search.reason ?? ''}
                  onValueChange={(reason) => onSearch({ reason: reason || undefined })}
                />
                <FacetMenu
                  icon={CircleDot}
                  label={t('admin.disputes.filters.sla')}
                  renderTriggerLabel={facetTrigger(t('admin.disputes.filters.sla'))}
                  allLabel={t('admin.platform.all')}
                  options={(['24h', 'later'] as const).map((value) => ({ value, label: t(`admin.disputes.filters.sla_${value}`) }))}
                  value={search.sla ?? ''}
                  onValueChange={(sla) => onSearch({ sla: (sla || undefined) as DisputesSearch['sla'] })}
                />
              </>
            }
            trailing={
              <>
                <FacetMenu
                  variant='ghost'
                  align='end'
                  icon={ListFilter}
                  label={t('admin.disputes.filters.view')}
                  renderTriggerLabel={(o) => `${t('admin.disputes.filters.view')}: ${String(o?.label ?? t('admin.platform.all'))}`}
                  options={[
                    { value: 'all', label: t('admin.platform.all') },
                    { value: 'mine', label: t('admin.disputes.filters.viewMine') },
                  ]}
                  value={search.view ?? 'all'}
                  onValueChange={(view) => onSearch({ view: view === 'mine' ? 'mine' : undefined })}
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

