import { Link, useNavigate } from '@tanstack/react-router';
import {
  ArrowUpDown,
  ChevronDown,
  FilePen,
  Inbox,
  ListFilter,
  Plus,
  Send,
  TrendingDown,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  bestLanded,
  useBuyerRfqsQuery,
  useBuyerRfqSummaryQuery,
  type BuyerRfq,
  type BuyerRfqStatus,
} from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { ChoiceMenu, FacetFilter } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { Tabs, TabsCount, TabsList, TabsTrigger } from '@/components/ui/tabs';
import {
  EMPTY_VALUE,
  formatDate,
  formatDelta,
  formatMoney,
  formatNumber,
  formatTime,
  formatWeekdayDate,
} from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { canCompare } from './shared';

const PAGE_SIZE = 20;
const HOUR = 3_600_000;
const STATUSES: BuyerRfqStatus[] = ['DRAFT', 'PUBLISHED', 'CLOSED', 'NEGOTIATING', 'AWARDED', 'CANCELLED'];
const ACTIVE: BuyerRfqStatus[] = ['PUBLISHED', 'CLOSED', 'NEGOTIATING'];
const DONE: BuyerRfqStatus[] = ['AWARDED', 'CANCELLED'];

type Tab = 'all' | 'active' | 'drafts' | 'done';
type Sort = 'deadline' | 'created';
type DeadlineBucket = 'h48' | 'd7' | 'later' | 'past';

const inTab = (rfq: BuyerRfq, tab: Tab) =>
  tab === 'all' || (tab === 'active' && ACTIVE.includes(rfq.status)) || (tab === 'drafts' && rfq.status === 'DRAFT') || (tab === 'done' && DONE.includes(rfq.status));

function bucketOf(rfq: BuyerRfq): DeadlineBucket | null {
  if (!rfq.deadline) return null;
  const hours = (new Date(rfq.deadline).getTime() - Date.now()) / HOUR;
  return hours <= 0 ? 'past' : hours <= 48 ? 'h48' : hours <= 7 * 24 ? 'd7' : 'later';
}

/** SCR-113 Zapytania ofertowe (PF-02 step 1). 84: .01 Nowe zapytanie → SCR-114, .02 row → SCR-118, .03 Kontynuuj szkic → SCR-114. */
export function RequestsListScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const list = useBuyerRfqsQuery();
  const summary = useBuyerRfqSummaryQuery();
  const [search, setSearch] = React.useState('');
  const [statuses, setStatuses] = React.useState<string[]>([]);
  const [deadlines, setDeadlines] = React.useState<string[]>([]);
  const [categories, setCategories] = React.useState<string[]>([]);
  const [tab, setTab] = React.useState<Tab>('all');
  const [view, setView] = React.useState<'all' | 'action'>('all');
  const [sort, setSort] = React.useState<Sort>('deadline');
  const [page, setPage] = React.useState(1);

  const rfqs = React.useMemo(() => list.data ?? [], [list.data]);
  const categoryOptions = React.useMemo(() => [...new Set(rfqs.map((r) => r.category))].sort(), [rfqs]);

  const filtered = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    return rfqs.filter(
      (r) =>
        (!q || `${r.title} ${r.number}`.toLowerCase().includes(q)) &&
        (!statuses.length || statuses.includes(r.status)) &&
        (!deadlines.length || deadlines.includes(bucketOf(r) ?? '')) &&
        (!categories.length || categories.includes(r.category)) &&
        (view === 'all' || r.status === 'CLOSED' || r.status === 'DRAFT' || r.questions.some((x) => !x.answer)),
    );
  }, [rfqs, search, statuses, deadlines, categories, view]);

  const rows = React.useMemo(() => {
    const active = (r: BuyerRfq) => (ACTIVE.includes(r.status) ? 0 : r.status === 'DRAFT' ? 2 : 1);
    return filtered
      .filter((r) => inTab(r, tab))
      .sort((a, b) =>
        sort === 'created'
          ? b.createdAt.localeCompare(a.createdAt)
          : active(a) - active(b) || (ACTIVE.includes(a.status) ? (a.deadline ?? '').localeCompare(b.deadline ?? '') : (b.deadline ?? '').localeCompare(a.deadline ?? '')),
      );
  }, [filtered, tab, sort]);

  const open = (rfq: BuyerRfq) =>
    rfq.status === 'DRAFT'
      ? navigate({ to: '/buyer/requests/new', search: { step: 1, draft: rfq.id } })
      : navigate({ to: '/buyer/requests/$requestId', params: { requestId: rfq.number } });

  const columns = React.useMemo<DataTableColumn<BuyerRfq>[]>(
    () => [
      {
        id: 'rfq',
        header: t('buyer.rfq.list.table.rfq'),
        meta: { label: t('buyer.rfq.list.table.rfq'), mobile: 'title' },
        cell: ({ row }) => (
          <div className='flex min-w-0 flex-col'>
            <span className='type-body truncate text-foreground'>{row.original.title || t('buyer.rfq.list.untitled')}</span>
            <span className='type-caption truncate font-mono text-muted-foreground'>{row.original.number}</span>
          </div>
        ),
      },
      {
        id: 'status',
        header: t('buyer.rfq.list.table.status'),
        meta: { label: t('buyer.rfq.list.table.status'), width: '170px', type: 'status', mobile: 'trailing' },
        cell: ({ row }) => <StatusChip machine='rfq' status={row.original.status} label={t(`buyer.rfq.status.${row.original.status}`)} />,
      },
      {
        id: 'deadline',
        header: t('buyer.rfq.list.table.deadline'),
        meta: { label: t('buyer.rfq.list.table.deadline'), width: '210px' },
        cell: ({ row }) => {
          const { deadline, status } = row.original;
          if (!deadline) return EMPTY_VALUE;
          return (
            <span className='type-body whitespace-nowrap'>
              {status === 'PUBLISHED' ? `${formatWeekdayDate(deadline)}, ${formatTime(deadline)}` : ACTIVE.includes(status) ? formatWeekdayDate(deadline) : formatDate(deadline)}
            </span>
          );
        },
      },
      {
        id: 'lines',
        header: t('buyer.rfq.list.table.lines'),
        meta: { label: t('buyer.rfq.list.table.lines'), width: '90px', type: 'number' },
        cell: ({ row }) => row.original.lines.length,
      },
      {
        id: 'bids',
        header: t('buyer.rfq.list.table.bids'),
        meta: { label: t('buyer.rfq.list.table.bids'), width: '110px' },
        cell: ({ row }) => (row.original.status === 'DRAFT' ? EMPTY_VALUE : t('buyer.rfq.common.bids', { count: row.original.bids.length })),
      },
      {
        id: 'best',
        header: t('buyer.rfq.list.table.best'),
        meta: { label: t('buyer.rfq.list.table.best'), width: '170px', type: 'number' },
        cell: ({ row }) => {
          const rfq = row.original;
          // Prices stay hidden until the deadline (sealed bids).
          const value = rfq.status === 'AWARDED' ? rfq.award?.totalNet : rfq.status === 'PUBLISHED' || rfq.status === 'DRAFT' ? null : bestLanded(rfq);
          return value ? <span className='type-body-strong tabular-nums'>{formatMoney(value)}</span> : EMPTY_VALUE;
        },
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => {
          const rfq = row.original;
          const param = { requestId: rfq.number };
          return (
            <ActionsCell
              label={t('buyer.rfq.common.more')}
              actions={
                rfq.status === 'DRAFT'
                  ? [{ label: t('buyer.rfq.list.actions.continue'), icon: FilePen, onSelect: () => open(rfq) }]
                  : [
                      { label: t('buyer.rfq.list.actions.open'), onSelect: () => open(rfq) },
                      ...(canCompare(rfq) ? [{ label: t('buyer.rfq.list.actions.compare'), onSelect: () => navigate({ to: '/buyer/requests/$requestId/compare', params: param }) }] : []),
                      ...(rfq.status === 'AWARDED' ? [{ label: t('buyer.rfq.list.actions.result'), onSelect: () => navigate({ to: '/buyer/requests/$requestId/result', params: param }) }] : []),
                      ...(ACTIVE.includes(rfq.status)
                        ? [
                            {
                              label: t('buyer.rfq.list.actions.cancel'),
                              destructive: true,
                              separated: true,
                              onSelect: () => navigate({ to: '/buyer/requests/$requestId', params: param, search: { dialog: 'DLG-113' } }),
                            },
                          ]
                        : []),
                    ]
              }
            />
          );
        },
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t],
  );

  const active = rfqs.filter((r) => ACTIVE.includes(r.status));
  const endingSoon = active.filter((r) => bucketOf(r) === 'h48').length;
  const drafts = rfqs.filter((r) => r.status === 'DRAFT');
  const isFiltered = Boolean(search || statuses.length || deadlines.length || categories.length || view !== 'all' || tab !== 'all');
  const kpiLoading = list.isLoading || summary.isLoading;
  const newRequest = (
    <Link to='/buyer/requests/new' search={{ step: 1 }} className={buttonVariants()}>
      <Plus aria-hidden />
      {t('buyer.rfq.list.new')}
    </Link>
  );
  const tabs: Tab[] = ['all', 'active', 'drafts', 'done'];

  return (
    <ListPage
      header={{ title: t('buyer.rfq.list.title'), subtitle: t('buyer.rfq.list.subtitle'), actions: newRequest }}
      above={
        rfqs.length > 0 || kpiLoading ? (
          <KpiGrid label={t('buyer.rfq.list.kpi.label')}>
            <KpiCard
              label={t('buyer.rfq.list.kpi.active')}
              icon={Send}
              loading={kpiLoading}
              value={active.length}
              delta={{ value: '', direction: 'up' }}
              comparison={endingSoon ? t('buyer.rfq.list.kpi.activeHint', { count: endingSoon }) : t('buyer.rfq.list.kpi.activeNone')}
            />
            <KpiCard
              label={t('buyer.rfq.list.kpi.bids')}
              icon={Inbox}
              loading={kpiLoading}
              error={summary.isError}
              onRetry={() => void summary.refetch()}
              value={summary.data?.offers30d}
              delta={{ value: '', direction: 'up' }}
              comparison={t('buyer.rfq.list.kpi.bidsHint', { avg: formatNumber(summary.data?.avgOffersPerRfq ?? 0, { maximumFractionDigits: 1 }) })}
            />
            <KpiCard
              label={t('buyer.rfq.list.kpi.savings')}
              icon={TrendingDown}
              loading={kpiLoading}
              error={summary.isError}
              onRetry={() => void summary.refetch()}
              value={summary.data ? formatDelta(summary.data.savingsVsTargetPct) : undefined}
              delta={{ value: '', direction: 'up' }}
              comparison={t('buyer.rfq.list.kpi.savingsHint', { year: new Date().getFullYear() })}
            />
            <KpiCard
              label={t('buyer.rfq.list.kpi.drafts')}
              icon={FilePen}
              loading={kpiLoading}
              value={drafts.length}
              delta={{ value: '', direction: 'up' }}
              comparison={drafts[0]?.number ?? t('buyer.rfq.list.kpi.draftsNone')}
            />
          </KpiGrid>
        ) : null
      }
      filters={{
        search: { value: search, onChange: (v) => (setSearch(v), setPage(1)), placeholder: t('buyer.rfq.list.search') },
        filters: (
          <>
            <FacetFilter
              label={t('buyer.rfq.list.filters.status')}
              options={STATUSES.map((s) => ({ value: s, label: t(`buyer.rfq.status.${s}`) }))}
              selected={statuses}
              onChange={(v) => (setStatuses(v), setPage(1))}
            />
            <FacetFilter
              label={t('buyer.rfq.list.filters.deadline')}
              options={(['h48', 'd7', 'later', 'past'] as const).map((b) => ({ value: b, label: t(`buyer.rfq.list.filters.deadlines.${b}`) }))}
              selected={deadlines}
              onChange={(v) => (setDeadlines(v), setPage(1))}
            />
            <FacetFilter
              label={t('buyer.rfq.list.filters.category')}
              options={categoryOptions.map((c) => ({ value: c, label: c }))}
              selected={categories}
              onChange={(v) => (setCategories(v), setPage(1))}
            />
          </>
        ),
        trailing: (
          <>
            <ChoiceMenu
              value={view}
              onChange={(v) => setView(v as 'all' | 'action')}
              options={[
                { value: 'all', label: t('buyer.rfq.list.filters.viewAll') },
                { value: 'action', label: t('buyer.rfq.list.filters.viewAction') },
              ]}
              trigger={
                <Button variant='ghost' size='sm' className='text-sm'>
                  <ListFilter aria-hidden />
                  {t('buyer.rfq.list.filters.view', { value: t(view === 'all' ? 'buyer.rfq.list.filters.viewAll' : 'buyer.rfq.list.filters.viewAction') })}
                  <ChevronDown aria-hidden className='text-muted-foreground' />
                </Button>
              }
            />
            <ChoiceMenu
              value={sort}
              onChange={(v) => setSort(v as Sort)}
              options={[
                { value: 'deadline', label: t('buyer.rfq.list.filters.sortDeadline') },
                { value: 'created', label: t('buyer.rfq.list.filters.sortCreated') },
              ]}
              trigger={
                <Button variant='outline' size='sm' className='text-sm'>
                  <ArrowUpDown aria-hidden />
                  {t('buyer.rfq.list.filters.sort', { value: t(sort === 'deadline' ? 'buyer.rfq.list.filters.sortDeadline' : 'buyer.rfq.list.filters.sortCreated') })}
                </Button>
              }
            />
          </>
        ),
      }}
      table={{
        label: t('buyer.rfq.list.table.label'),
        columns,
        data: rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
        getRowId: (r) => r.id,
        loading: list.isLoading,
        error: list.isError ? { onRetry: () => void list.refetch() } : null,
        onRowClick: open,
        toolbar: () => (
          <Tabs value={tab} onValueChange={(v) => (setTab(v as Tab), setPage(1))}>
            <TabsList variant='line' aria-label={t('buyer.rfq.list.tabs.label')}>
              {tabs.map((id) => (
                <TabsTrigger key={id} value={id}>
                  {t(`buyer.rfq.list.tabs.${id}`)}
                  <TabsCount>{filtered.filter((r) => inTab(r, id)).length}</TabsCount>
                </TabsTrigger>
              ))}
            </TabsList>
          </Tabs>
        ),
        empty: (
          <EmptyState
            size={isFiltered ? 'inline' : 'page'}
            title={isFiltered ? t('buyer.rfq.list.emptyFiltered') : t('buyer.rfq.list.empty')}
            description={isFiltered ? undefined : t('buyer.rfq.list.emptyText')}
            actions={isFiltered ? undefined : newRequest}
          />
        ),
      }}
      pagination={rows.length > 0 ? { page, pageSize: PAGE_SIZE, total: rows.length, onPageChange: setPage, itemLabel: t('buyer.rfq.list.itemLabel') } : undefined}
    />
  );
}
