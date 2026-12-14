import { Link, useNavigate } from '@tanstack/react-router';
import {
  Award,
  ChevronDown,
  EyeOff,
  ListFilter,
  Gavel,
  Globe,
  Inbox,
  Mail,
  Send,
  Tag,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useSellerRfqBoardQuery, useSellerRfqSummaryQuery, type SellerRfq } from '@/api/rfq';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell } from '@/components/data/DataTableCells';
import { ChoiceMenu, FacetFilter } from '@/components/data/FacetMenu';
import { KpiCard } from '@/components/data/KpiCard';
import { KpiGrid } from '@/components/data/KpiGrid';
import { EmptyState } from '@/components/feedback/EmptyState';
import { InfoNote } from '@/components/feedback/Notice';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import { formatMoney, formatTime, formatWeekdayDate } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';


import { RemainingChip } from './bid-cells';

const PAGE_SIZE = 20;
const SCOPE_ICON = { INVITATION: Mail, CATEGORY: Tag, PUBLIC: Globe } as const;
const SCOPE_TONE = { INVITATION: 'info', CATEGORY: 'neutral', PUBLIC: 'neutral' } as const;

type DeadlineBucket = 'd3' | 'd7' | 'later';
const bucketOf = (deadline: string): DeadlineBucket => {
  const days = (new Date(deadline).getTime() - Date.now()) / 86_400_000;
  return days <= 3 ? 'd3' : days <= 7 ? 'd7' : 'later';
};

/** SCR-217 Zapytania dla mnie (PF-02 step 9). 84: SCR-217.01 row → SCR-218, .02 category filter. */
export function RfqBoardScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const board = useSellerRfqBoardQuery();
  const summary = useSellerRfqSummaryQuery();
  const [search, setSearch] = React.useState('');
  const [categories, setCategories] = React.useState<string[]>([]);
  const [deadlines, setDeadlines] = React.useState<string[]>([]);
  const [scopes, setScopes] = React.useState<string[]>([]);
  const [view, setView] = React.useState<'all' | 'matching'>('all');
  const [page, setPage] = React.useState(1);

  const rfqs = React.useMemo(() => board.data ?? [], [board.data]);
  const categoryOptions = React.useMemo(() => [...new Set(rfqs.map((r) => r.category))].sort(), [rfqs]);

  const rows = React.useMemo(() => {
    const q = search.trim().toLowerCase();
    return rfqs.filter(
      (r) =>
        (!q || `${r.title} ${r.buyerName} ${r.number}`.toLowerCase().includes(q)) &&
        (!categories.length || categories.includes(r.category)) &&
        (!deadlines.length || deadlines.includes(bucketOf(r.deadline))) &&
        (!scopes.length || scopes.includes(r.scope)) &&
        (view === 'all' || r.lines.some((l) => l.matchedOfferId)),
    );
  }, [rfqs, search, categories, deadlines, scopes, view]);

  const open = (rfq: SellerRfq) => navigate({ to: '/supplier/bids/board/$rfqId', params: { rfqId: rfq.id } });

  const columns = React.useMemo<DataTableColumn<SellerRfq>[]>(
    () => [
      {
        id: 'rfq',
        header: t('supplier.sales.board.table.rfq'),
        meta: { label: t('supplier.sales.board.table.rfq'), mobile: 'title' },
        cell: ({ row }) => (
          <div className='flex min-w-0 flex-col'>
            <span className='type-body truncate text-foreground'>{row.original.title}</span>
            <span className='type-caption truncate text-muted-foreground'>
              {row.original.buyerName} · {row.original.buyerCity}
            </span>
          </div>
        ),
      },
      {
        id: 'scope',
        header: t('supplier.sales.board.table.scope'),
        meta: { label: t('supplier.sales.board.table.scope'), width: '150px', mobile: 'trailing' },
        cell: ({ row }) => (
          <StatusChip
            tone={SCOPE_TONE[row.original.scope]}
            icon={SCOPE_ICON[row.original.scope]}
            label={t(`supplier.sales.board.scope.${row.original.scope}`)}
          />
        ),
      },
      {
        id: 'deadline',
        header: t('supplier.sales.board.table.deadline'),
        meta: { label: t('supplier.sales.board.table.deadline'), width: '190px' },
        cell: ({ row }) => (
          <span className='type-body whitespace-nowrap'>
            {formatWeekdayDate(row.original.deadline)}, {formatTime(row.original.deadline)}
          </span>
        ),
      },
      {
        id: 'lines',
        header: t('supplier.sales.board.table.lines'),
        meta: { label: t('supplier.sales.board.table.lines'), width: '90px', type: 'number' },
        cell: ({ row }) => row.original.lines.length,
      },
      {
        id: 'matches',
        header: t('supplier.sales.board.table.matches'),
        meta: { label: t('supplier.sales.board.table.matches'), width: '130px' },
        cell: ({ row }) =>
          t('supplier.sales.common.of', {
            matched: row.original.lines.filter((l) => l.matchedOfferId).length,
            total: row.original.lines.length,
          }),
      },
      {
        id: 'remaining',
        header: t('supplier.sales.board.table.remaining'),
        meta: { label: t('supplier.sales.board.table.remaining'), width: '120px' },
        cell: ({ row }) => <RemainingChip deadline={row.original.deadline} />,
      },
      {
        id: 'actions',
        header: '',
        meta: { type: 'actions', width: '56px', mobile: 'hidden' },
        cell: ({ row }) => (
          <ActionsCell
            label={t('supplier.sales.common.more')}
            actions={[
              { label: t('supplier.sales.board.table.open'), onSelect: () => open(row.original) },
              {
                label: t('supplier.sales.board.table.submit'),
                icon: Send,
                onSelect: () => navigate({ to: '/supplier/bids/$rfqId/submit', params: { rfqId: row.original.id } }),
              },
            ]}
          />
        ),
      },
    ],
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [t],
  );

  const invitations = rfqs.filter((r) => r.scope === 'INVITATION');
  const filtered = Boolean(search || categories.length || deadlines.length || scopes.length || view !== 'all');
  const kpiLoading = board.isLoading || summary.isLoading;

  return (
    <div className='flex min-w-0 flex-col gap-4'>
      <ListPage
        header={{
          title: t('supplier.sales.board.title'),
          subtitle: t('supplier.sales.board.subtitle'),
          actions: (
            <Link to='/supplier/bids' className={buttonVariants({ variant: 'outline' })}>
              <Inbox aria-hidden />
              {t('supplier.sales.board.myBids')}
            </Link>
          ),
        }}
        above={
          rfqs.length > 0 || kpiLoading ? (
            <KpiGrid label={t('supplier.sales.board.kpi.label')}>
              <KpiCard
                label={t('supplier.sales.board.kpi.open')}
                icon={Gavel}
                loading={kpiLoading}
                value={rfqs.length}
                delta={{ value: '', direction: 'up' }}
                comparison={t('supplier.sales.board.kpi.openHint')}
              />
              <KpiCard
                label={t('supplier.sales.board.kpi.invitations')}
                icon={Mail}
                loading={kpiLoading}
                value={invitations.length}
                delta={{ value: '', direction: 'up' }}
                comparison={invitations.map((r) => r.buyerName).join(', ') || undefined}
              />
              <KpiCard
                label={t('supplier.sales.board.kpi.submitted')}
                icon={Send}
                loading={kpiLoading}
                error={summary.isError}
                onRetry={() => void summary.refetch()}
                value={summary.data?.submitted30d}
                delta={{ value: '', direction: 'up' }}
                comparison={t('supplier.sales.board.kpi.submittedHint', { rate: summary.data?.winRatePct ?? 0 })}
              />
              <KpiCard
                label={t('supplier.sales.board.kpi.won')}
                icon={Award}
                loading={kpiLoading}
                error={summary.isError}
                onRetry={() => void summary.refetch()}
                value={summary.data?.wonLines}
                delta={{ value: '', direction: 'up' }}
                comparison={t('supplier.sales.board.kpi.wonHint', { value: formatMoney(summary.data?.wonValue) })}
              />
            </KpiGrid>
          ) : null
        }
        filters={{
          search: { value: search, onChange: (v) => (setSearch(v), setPage(1)), placeholder: t('supplier.sales.board.search') },
          filters: (
            <>
              <FacetFilter
                label={t('supplier.sales.board.filters.category')}
                options={categoryOptions.map((c) => ({ value: c, label: c }))}
                selected={categories}
                onChange={setCategories}
              />
              <FacetFilter
                label={t('supplier.sales.board.filters.deadline')}
                options={(['d3', 'd7', 'later'] as const).map((b) => ({
                  value: b,
                  label: t(`supplier.sales.board.filters.${b === 'd3' ? 'deadline3' : b === 'd7' ? 'deadline7' : 'deadlineLater'}`),
                }))}
                selected={deadlines}
                onChange={setDeadlines}
              />
              <FacetFilter
                label={t('supplier.sales.board.filters.scope')}
                options={(['INVITATION', 'CATEGORY', 'PUBLIC'] as const).map((s) => ({ value: s, label: t(`supplier.sales.board.scope.${s}`) }))}
                selected={scopes}
                onChange={setScopes}
              />
            </>
          ),
          trailing: (
            <ChoiceMenu
              value={view}
              onChange={(v) => setView(v as 'all' | 'matching')}
              options={[
                { value: 'all', label: t('supplier.sales.board.filters.viewAll') },
                { value: 'matching', label: t('supplier.sales.board.filters.viewMatching') },
              ]}
              trigger={
                <Button variant='ghost' size='sm' className='text-sm'>
                  <ListFilter aria-hidden />
                  {t('supplier.sales.board.filters.view', {
                    value: t(view === 'all' ? 'supplier.sales.board.filters.viewAll' : 'supplier.sales.board.filters.viewMatching'),
                  })}
                  <ChevronDown aria-hidden className='text-muted-foreground' />
                </Button>
              }
            />
          ),
        }}
        table={{
          label: t('supplier.sales.board.table.label'),
          columns,
          data: rows.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE),
          getRowId: (r) => r.id,
          loading: board.isLoading,
          error: board.isError ? { onRetry: () => void board.refetch() } : null,
          onRowClick: open,
          empty: (
            <EmptyState
              size={filtered ? 'inline' : 'page'}
              title={filtered ? t('supplier.sales.board.emptyFiltered') : t('supplier.sales.board.empty')}
              description={filtered ? undefined : t('supplier.sales.board.emptyText')}
            />
          ),
        }}
        pagination={
          rows.length > 0
            ? { page, pageSize: PAGE_SIZE, total: rows.length, onPageChange: setPage, itemLabel: t('supplier.sales.board.itemLabel') }
            : undefined
        }
      />
      {rfqs.length > 0 ? <InfoNote icon={EyeOff}>{t('supplier.sales.board.note')}</InfoNote> : null}
    </div>
  );
}
