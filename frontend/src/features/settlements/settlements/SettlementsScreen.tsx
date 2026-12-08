import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CircleDot, Download, FileSearch, Scale } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { toGrosze } from '@/api/billing/invoice-money';
import { downloadSettlementFile, useCounterpartyBalances, useOpenItems, useSettlementExceptions } from '@/api/billing/settlements';
import type { AgingBucket, CounterpartyBalanceRow, SettlementFileKind, SettlementFileParams, SettlementSide } from '@/api/billing/settlements-types';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { DataPagination } from '@/components/data/DataPagination';
import { DataTable } from '@/components/data/DataTable';
import { NumberCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import { FilterBar, type ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Notice } from '@/components/feedback/Notice';
import { PageHeader } from '@/components/layout/PageHeader';
import { toast } from '@/components/overlays/toast';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';
import { Switch } from '@/components/ui/switch';
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs';
import { formatMoney, formatNumber } from '@/lib/format';

import { WrapCell } from '../../trade/trade-cells';
import { staticColumns } from '../../warehouse/shared/columns';
import { FINANCE_PATHS } from '../finance-paths';
import { useSettlementError } from '../settlement-errors';

import { AgingTable } from './AgingTable';
import { ExceptionsList } from './ExceptionsList';
import { OpenItemsTable } from './OpenItemsTable';
import { balancesFilterOf, BUCKETS, openItemsFilterOf, SETTLEMENTS_PAGE_SIZE, tabOf, TABS, type SettlementsSearch, type SettlementsTab } from './settlements-search';

/** The exceptions are grouped by type, so they are loaded in one go (the server's page cap) instead of paged: a group never repeats across pages. */
const EXCEPTIONS_LIMIT = 100;

export interface SettlementsScreenProps {
  /** The tab, filters and page as they are in the URL. */
  search: SettlementsSearch;
  /** Writes the new state back to the URL. */
  onSearchChange: (next: SettlementsSearch) => void;
}

const compact = (search: SettlementsSearch): SettlementsSearch =>
  Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined && v !== '' && v !== false)) as SettlementsSearch;

const positive = (amount: string): boolean => (toGrosze(amount) ?? 0n) > 0n;

/**
 * SCR-F05 Rozrachunki: the balance per counterparty, open receivables and payables, aging and the matters to clear up. The tab
 * and the filters live in the URL; every tab but the last exports its own CSV (of the filters it shows).
 */
export function SettlementsScreen({ search, onSearchChange }: SettlementsScreenProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const tab = tabOf(search);
  const [exporting, setExporting] = React.useState(false);

  const download = async <K extends SettlementFileKind>(kind: K, params: SettlementFileParams[K]) => {
    setExporting(true);
    try {
      const { truncated } = await downloadSettlementFile(kind, params);
      if (truncated) toast.warning(t('settlement.settlements.csvTruncated'));
    } catch (error) {
      toast.error(t('settlement.settlements.csvError'), { description: toError(error).description });
    } finally {
      setExporting(false);
    }
  };
  const csv = (): void => {
    if (tab === 'counterparties') void download('balances-csv', balancesFilterOf(search));
    else if (tab === 'receivables') void download('open-items-csv', openItemsFilterOf(search, 'RECEIVABLE'));
    else if (tab === 'payables') void download('open-items-csv', openItemsFilterOf(search, 'PAYABLE'));
  };
  const hasCsv = tab === 'counterparties' || tab === 'receivables' || tab === 'payables';

  return (
    <div className='flex min-w-0 flex-col gap-5'>
      <PageHeader
        type='list'
        title={t('settlement.settlements.title')}
        subtitle={t('settlement.settlements.subtitle')}
        actions={
          hasCsv ? (
            <Button type='button' variant='outline' onClick={csv} disabled={exporting}>
              <Download aria-hidden />
              {t('settlement.settlements.csv')}
            </Button>
          ) : undefined
        }
      />
      <Tabs value={tab} onValueChange={next => onSearchChange(next === 'counterparties' ? {} : { tab: next as SettlementsTab as Exclude<SettlementsTab, 'counterparties'> })} className='min-w-0'>
        <TabsList variant='line' aria-label={t('settlement.settlements.tabsLabel')}>
          {TABS.map(id => (
            <TabsTrigger key={id} value={id}>
              {t(`settlement.settlements.tabs.${id}`)}
            </TabsTrigger>
          ))}
        </TabsList>
        <TabsContent value={tab} className='pt-4'>
          {tab === 'counterparties' ? <BalancesTab search={search} onSearchChange={onSearchChange} /> : null}
          {tab === 'receivables' ? <OpenItemsTab side='RECEIVABLE' search={search} onSearchChange={onSearchChange} /> : null}
          {tab === 'payables' ? <OpenItemsTab side='PAYABLE' search={search} onSearchChange={onSearchChange} /> : null}
          {tab === 'aging' ? (
            <div className='flex min-w-0 flex-col gap-5'>
              <AgingTable side='RECEIVABLE' onCsv={() => void download('aging-csv', { side: 'RECEIVABLE' })} csvBusy={exporting} />
              <AgingTable side='PAYABLE' onCsv={() => void download('aging-csv', { side: 'PAYABLE' })} csvBusy={exporting} />
            </div>
          ) : null}
          {tab === 'exceptions' ? <ExceptionsTab /> : null}
        </TabsContent>
      </Tabs>
    </div>
  );
}

interface TabProps {
  search: SettlementsSearch;
  onSearchChange: (next: SettlementsSearch) => void;
}

const pageOf = (search: SettlementsSearch) => search.page ?? 1;

function paginationOf({ search, onSearchChange, total }: TabProps & { total: number }): React.ReactNode {
  if (total <= SETTLEMENTS_PAGE_SIZE) return undefined;
  return (
    <DataPagination
      type='simple'
      page={pageOf(search)}
      pageSize={SETTLEMENTS_PAGE_SIZE}
      total={total}
      onPageChange={next => onSearchChange(compact({ ...search, page: next > 1 ? next : undefined }))}
    />
  );
}

/** The caption of the interest column: an estimate from today's overdue amount, not a booked amount. */
export function InterestNote() {
  const { t } = useTranslation();
  return <p className='type-caption px-4 py-2 text-muted-foreground'>* {t('settlement.interestNote')}</p>;
}

function OverdueSwitch({ search, change }: { search: SettlementsSearch; change: (patch: Partial<SettlementsSearch>) => void }) {
  const { t } = useTranslation();
  return (
    <label className='type-body flex items-center gap-2 whitespace-nowrap'>
      <Switch
        checked={search.overdueOnly === true}
        onCheckedChange={checked => change({ overdueOnly: checked ? true : undefined })}
        aria-label={t('settlement.settlements.filters.overdueOnly')}
      />
      {t('settlement.settlements.filters.overdueOnly')}
    </label>
  );
}

function BalancesTab({ search, onSearchChange }: TabProps) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useCounterpartyBalances({ q: search.q, overdueOnly: search.overdueOnly, page: pageOf(search) - 1, size: SETTLEMENTS_PAGE_SIZE });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const filtered = Boolean(search.q || search.overdueOnly);
  const change = (patch: Partial<SettlementsSearch>) => onSearchChange(compact({ ...search, ...patch, page: undefined }));
  const clearAll = () => onSearchChange(search.tab ? { tab: search.tab } : {});
  const showInterest = rows.some(r => r.interestEstimate !== null);
  const col = React.useMemo(() => createColumnHelper<CounterpartyBalanceRow>(), []);
  const open = (row: CounterpartyBalanceRow) => void navigate({ to: FINANCE_PATHS.counterparty(row.counterpartyId) });

  const side = (open: string, overdue: string) => (
    <span className='flex flex-col items-end'>
      <NumberCell>{formatMoney(open)}</NumberCell>
      {positive(overdue) ? <span className='type-caption text-status-danger-fg'>{t('settlement.settlements.counterparties.overdueIn', { amount: formatMoney(overdue) })}</span> : null}
    </span>
  );
  const columns: DataTableColumn<CounterpartyBalanceRow>[] = staticColumns([
    col.accessor(r => r.name, {
      id: 'name',
      header: t('settlement.settlements.counterparties.columns.name'),
      meta: { label: t('settlement.settlements.counterparties.columns.name'), width: '220px', mobile: 'title' },
      cell: ({ row }) => (
        <WrapCell
          secondary={row.original.nip ? `NIP ${row.original.nip}` : undefined}
        >
          <Link to={FINANCE_PATHS.counterparty(row.original.counterpartyId)} className='text-primary hover:underline' onClick={event => event.stopPropagation()}>
            {row.original.name}
          </Link>
        </WrapCell>
      ),
    }),
    col.accessor(r => r.receivableOpen, {
      id: 'receivable',
      header: t('settlement.settlements.counterparties.columns.receivable'),
      meta: { type: 'number', label: t('settlement.settlements.counterparties.columns.receivable'), width: '140px' },
      cell: ({ row }) => side(row.original.receivableOpen, row.original.receivableOverdue),
    }),
    col.accessor(r => r.payableOpen, {
      id: 'payable',
      header: t('settlement.settlements.counterparties.columns.payable'),
      meta: { type: 'number', label: t('settlement.settlements.counterparties.columns.payable'), width: '140px' },
      cell: ({ row }) => side(row.original.payableOpen, row.original.payableOverdue),
    }),
    col.accessor(r => r.unallocatedIn, {
      id: 'unallocated',
      header: t('settlement.settlements.counterparties.columns.unallocated'),
      meta: { type: 'number', label: t('settlement.settlements.counterparties.columns.unallocated'), width: '120px' },
      cell: ({ row }) =>
        positive(row.original.unallocatedIn) || positive(row.original.unallocatedOut) ? (
          <span className='flex flex-col items-end'>
            {positive(row.original.unallocatedIn) ? <NumberCell>{t('settlement.settlements.counterparties.unallocatedIn', { amount: formatMoney(row.original.unallocatedIn) })}</NumberCell> : null}
            {positive(row.original.unallocatedOut) ? <NumberCell>{t('settlement.settlements.counterparties.unallocatedOut', { amount: formatMoney(row.original.unallocatedOut) })}</NumberCell> : null}
          </span>
        ) : (
          <NumberCell className='text-muted-foreground'>—</NumberCell>
        ),
    }),
    col.accessor(r => r.net, {
      id: 'net',
      header: t('settlement.settlements.counterparties.columns.net'),
      meta: { type: 'number', label: t('settlement.settlements.counterparties.columns.net'), width: '120px', mobile: 'trailing' },
      cell: ({ row }) => {
        const net = toGrosze(row.original.net) ?? 0n;
        return (
          <span className='flex flex-col items-end'>
            <NumberCell>{formatMoney(row.original.net)}</NumberCell>
            {net !== 0n ? <span className='type-caption text-muted-foreground'>{t(net > 0n ? 'settlement.settlements.counterparties.owesUs' : 'settlement.settlements.counterparties.weOwe')}</span> : null}
          </span>
        );
      },
    }),
    col.accessor(r => r.oldestOverdueDays ?? 0, {
      id: 'delay',
      header: t('settlement.settlements.counterparties.columns.delay'),
      meta: { label: t('settlement.settlements.counterparties.columns.delay'), width: '70px' },
      cell: ({ row }) => ((row.original.oldestOverdueDays ?? 0) > 0 ? t('settlement.days', { count: row.original.oldestOverdueDays! }) : <span className='text-muted-foreground'>—</span>),
    }),
    ...(showInterest
      ? [
          col.accessor(r => r.interestEstimate ?? '', {
            id: 'interest',
            header: `${t('settlement.openItems.columns.interest')}*`,
            meta: { type: 'number', label: t('settlement.openItems.columns.interest'), width: '110px' },
            cell: ({ row }) => (row.original.interestEstimate === null || !positive(row.original.interestEstimate) ? <NumberCell className='text-muted-foreground'>—</NumberCell> : <NumberCell>{formatMoney(row.original.interestEstimate)}</NumberCell>),
          }),
        ]
      : []),
  ]);

  const activeFilters: ActiveFilter[] = [
    ...(search.q ? [{ id: 'q', label: `${t('settlement.settlements.filters.search')}: ${search.q}`, onRemove: () => change({ q: undefined }) }] : []),
    ...(search.overdueOnly ? [{ id: 'overdue', label: t('settlement.settlements.filters.overdueOnly'), onRemove: () => change({ overdueOnly: undefined }) }] : []),
  ];

  return (
    <div className='flex min-w-0 flex-col gap-3'>
      <FilterBar
        search={{ value: search.q ?? '', onChange: value => change({ q: value.trim() || undefined }), placeholder: t('settlement.settlements.filters.searchPlaceholder') }}
        filters={<OverdueSwitch search={search} change={change} />}
        activeFilters={activeFilters}
        onClearAll={clearAll}
        resultCount={filtered ? total : undefined}
      />
      <p className='type-caption text-muted-foreground'>{t('settlement.settlements.balanceHint')}</p>
      <DataTable<CounterpartyBalanceRow>
        label={t('settlement.settlements.counterparties.tableLabel')}
        columns={columns}
        data={rows}
        getRowId={r => r.counterpartyId}
        loading={query.isLoading}
        error={query.isError ? { onRetry: () => void query.refetch() } : null}
        onRowClick={open}
        empty={
          filtered ? (
            <EmptyState size='inline' icon={FileSearch} title={t('settlement.settlements.filteredEmpty')} actions={<Button variant='outline' onClick={clearAll}>{t('settlement.settlements.clearFilters')}</Button>} />
          ) : (
            <EmptyState size='inline' icon={Scale} title={t('settlement.settlements.counterparties.empty.title')} description={t('settlement.settlements.counterparties.empty.description')} />
          )
        }
        footer={
          <>
            {showInterest ? <InterestNote /> : null}
            {paginationOf({ search, onSearchChange, total })}
          </>
        }
      />
    </div>
  );
}

function OpenItemsTab({ side, search, onSearchChange }: TabProps & { side: SettlementSide }) {
  const { t } = useTranslation();
  const query = useOpenItems({ ...openItemsFilterOf(search, side), page: pageOf(search) - 1, size: SETTLEMENTS_PAGE_SIZE });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const filtered = Boolean(search.overdueOnly || search.bucket || search.counterpartyId);
  const change = (patch: Partial<SettlementsSearch>) => onSearchChange(compact({ ...search, ...patch, page: undefined }));
  const clearAll = () => onSearchChange(search.tab ? { tab: search.tab } : {});
  const activeFilters: ActiveFilter[] = [
    ...(search.overdueOnly ? [{ id: 'overdue', label: t('settlement.settlements.filters.overdueOnly'), onRemove: () => change({ overdueOnly: undefined }) }] : []),
    ...(search.counterpartyId ? [{ id: 'counterparty', label: t('settlement.settlements.filters.counterpartyChosen'), onRemove: () => change({ counterpartyId: undefined }) }] : []),
    ...(search.bucket ? [{ id: 'bucket', label: `${t('settlement.settlements.filters.bucket')}: ${t(`settlement.bucket.${search.bucket}`)}`, onRemove: () => change({ bucket: undefined }) }] : []),
  ];
  return (
    <div className='flex min-w-0 flex-col gap-3'>
      <FilterBar
        filters={
          <>
            <FacetMenu
              label={t('settlement.settlements.filters.bucket')}
              icon={CircleDot}
              value={search.bucket ?? ''}
              allLabel={t('settlement.settlements.filters.bucketAll')}
              options={BUCKETS.map(b => ({ value: b, label: t(`settlement.bucket.${b}`) }))}
              onValueChange={next => change({ bucket: (next || undefined) as AgingBucket | undefined })}
            />
            <OverdueSwitch search={search} change={change} />
          </>
        }
        activeFilters={activeFilters}
        onClearAll={clearAll}
        resultCount={filtered ? total : undefined}
      />
      <OpenItemsTable
        rows={rows}
        label={t(`settlement.settlements.${side === 'RECEIVABLE' ? 'receivables' : 'payables'}.tableLabel`)}
        showCounterparty
        loading={query.isLoading}
        error={query.isError ? { onRetry: () => void query.refetch() } : null}
        empty={
          filtered ? (
            <EmptyState size='inline' icon={FileSearch} title={t('settlement.settlements.filteredEmpty')} actions={<Button variant='outline' onClick={clearAll}>{t('settlement.settlements.clearFilters')}</Button>} />
          ) : (
            <EmptyState size='inline' icon={Scale} title={t(`settlement.settlements.${side === 'RECEIVABLE' ? 'receivables' : 'payables'}.empty`)} />
          )
        }
        footer={paginationOf({ search, onSearchChange, total })}
      />
    </div>
  );
}

function ExceptionsTab() {
  const { t } = useTranslation();
  const query = useSettlementExceptions(0, EXCEPTIONS_LIMIT);
  const rows = query.data?.content ?? [];
  const total = query.data?.totalElements ?? 0;
  if (query.isError) {
    return <Notice tone='danger' layout='inline' title={t('settlement.settlements.exceptions.loadError')} action={<Button variant='outline' size='sm' onClick={() => void query.refetch()}>{t('settlement.settlements.exceptions.retry')}</Button>} />;
  }
  if (query.isLoading) {
    return (
      <div className='flex flex-col gap-2'>
        <Skeleton className='h-16 w-full' />
        <Skeleton className='h-16 w-full' />
      </div>
    );
  }
  if (rows.length === 0) {
    return <EmptyState size='inline' icon={Scale} title={t('settlement.settlements.exceptions.empty.title')} description={t('settlement.settlements.exceptions.empty.description')} />;
  }
  return (
    <div className='flex min-w-0 flex-col gap-3'>
      <p className='type-caption text-muted-foreground'>{t('settlement.settlements.exceptions.total', { number: formatNumber(total) })}</p>
      {total > rows.length ? <Notice tone='warning' layout='inline' title={t('settlement.settlements.exceptions.truncated', { shown: formatNumber(rows.length), total: formatNumber(total) })} /> : null}
      <ExceptionsList rows={rows} truncated={total > rows.length} />
    </div>
  );
}
