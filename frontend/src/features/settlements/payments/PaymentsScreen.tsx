import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { CircleDot, Download, Eye, FileSearch, Landmark, Plus, ReceiptText, Wallet } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { toGrosze } from '@/api/billing/invoice-money';
import { downloadSettlementFile, useCashRegisters, usePaymentJournal } from '@/api/billing/settlements';
import type { PaymentDirection, PaymentMethodKind, PaymentRecordStatus, PaymentSummary } from '@/api/billing/settlements-types';
import { useCounterpartyQuery } from '@/api/trade';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell } from '@/components/data/DataTableCells';
import { FacetMenu } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { DatePicker } from '@/components/forms/DatePicker';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { Switch } from '@/components/ui/switch';
import { CounterpartyPicker } from '@/features/trade/counterparties/CounterpartyPicker';
import { useCan } from '@/lib/access';
import { formatDate, formatMoney, formatNumber, fromIsoDay, toIsoDay } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { WrapCell } from '../../trade/trade-cells';
import { staticColumns } from '../../warehouse/shared/columns';
import { FINANCE_PATHS } from '../finance-paths';
import { useSettlementError } from '../settlement-errors';

import { PaymentDialog } from './PaymentDialog';
import { hasJournalFilter, journalFilterOf, JOURNAL_PAGE_SIZE, type PaymentsSearch } from './payments-search';

const DIRECTIONS: PaymentDirection[] = ['IN', 'OUT'];
const METHODS: PaymentMethodKind[] = ['CASH', 'BANK_TRANSFER', 'CARD', 'OTHER'];
const STATUSES: PaymentRecordStatus[] = ['POSTED', 'CANCELLED'];

export interface PaymentsScreenProps {
  /** The filters and page as they are in the URL. */
  search: PaymentsSearch;
  /** Writes the new filters back to the URL. */
  onSearchChange: (next: PaymentsSearch) => void;
}

const compact = (search: PaymentsSearch): PaymentsSearch =>
  Object.fromEntries(Object.entries(search).filter(([, v]) => v !== undefined && v !== '' && v !== false)) as PaymentsSearch;

/** SCR-F03 Płatności: the payment journal (KP/KW, transfers, cards, other) with the filters of the API in the URL, CSV of the current filter. */
export function PaymentsScreen({ search, onSearchChange }: PaymentsScreenProps) {
  const { t } = useTranslation();
  const toError = useSettlementError();
  const navigate = useNavigate();
  const canOperate = useCan('finance.operate');
  const [dialog, setDialog] = React.useState<PaymentDirection | null>(null);
  const [exporting, setExporting] = React.useState(false);
  const page = search.page ?? 1;
  const query = usePaymentJournal({ ...journalFilterOf(search), page: page - 1, size: JOURNAL_PAGE_SIZE });
  const registers = useCashRegisters();
  const counterparty = useCounterpartyQuery(search.counterpartyId);
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const filtered = hasJournalFilter(search);
  const col = React.useMemo(() => createColumnHelper<PaymentSummary>(), []);
  const open = (row: PaymentSummary) => void navigate({ to: FINANCE_PATHS.payment(row.id) });
  const change = (patch: Partial<PaymentsSearch>) => onSearchChange(compact({ ...search, ...patch, page: undefined }));
  const clearAll = () => onSearchChange({});

  const exportCsv = async () => {
    setExporting(true);
    try {
      const { truncated } = await downloadSettlementFile('journal-csv', journalFilterOf(search));
      if (truncated) toast.warning(t('settlement.payments.csvTruncated'));
    } catch (error) {
      const copy = toError(error);
      toast.error(t('settlement.payments.csvError'), { description: copy.description as string | undefined });
    } finally {
      setExporting(false);
    }
  };

  const kindOf = (row: PaymentSummary) => (row.method === 'CASH' && row.docType ? row.docType : t(`settlement.method.${row.method}`));
  const columns: DataTableColumn<PaymentSummary>[] = staticColumns([
    col.accessor(r => r.date, {
      id: 'date',
      header: t('settlement.payments.columns.date'),
      meta: { label: t('settlement.payments.columns.date'), width: '100px' },
      cell: info => formatDate(info.getValue()),
    }),
    col.accessor(r => r.number, {
      id: 'number',
      header: t('settlement.payments.columns.number'),
      meta: { type: 'mono', label: t('settlement.payments.columns.number'), width: '150px', mobile: 'title' },
      cell: ({ row }) => (
        <span className='flex min-w-0 flex-col items-start gap-1'>
          <MonoCell className={row.original.status === 'CANCELLED' ? 'text-muted-foreground line-through' : undefined}>{row.original.number}</MonoCell>
          {row.original.status === 'CANCELLED' ? <StatusChip tone='danger' label={t('settlement.recordStatus.CANCELLED')} /> : null}
          {row.original.reversesNumber ? <span className='type-caption text-muted-foreground'>{t('settlement.payments.reverses', { number: row.original.reversesNumber })}</span> : null}
          {row.original.reversedByNumber ? <span className='type-caption text-muted-foreground'>{t('settlement.payments.reversedBy', { number: row.original.reversedByNumber })}</span> : null}
        </span>
      ),
    }),
    col.accessor(kindOf, {
      id: 'kind',
      header: t('settlement.payments.columns.kind'),
      meta: { label: t('settlement.payments.columns.kind'), width: '80px' },
      cell: info => info.getValue(),
    }),
    col.accessor(r => r.counterpartyName ?? r.partyName ?? '', {
      id: 'party',
      header: t('settlement.payments.columns.party'),
      meta: { label: t('settlement.payments.columns.party'), mobile: 'subtitle' },
      cell: ({ row }) => (
        <WrapCell secondary={row.original.description ?? undefined}>{row.original.counterpartyName ?? row.original.partyName ?? t('settlement.payments.noParty')}</WrapCell>
      ),
    }),
    col.accessor(r => r.amount, {
      id: 'amount',
      header: t('settlement.payments.columns.amount'),
      meta: { type: 'number', label: t('settlement.payments.columns.amount'), width: '120px', mobile: 'trailing' },
      cell: ({ row }) => (
        <NumberCell className={row.original.status === 'CANCELLED' ? 'text-muted-foreground line-through' : undefined}>
          {row.original.direction === 'IN' ? '+' : '−'}
          {formatMoney(row.original.amount)}
        </NumberCell>
      ),
    }),
    col.accessor(r => r.unallocated, {
      id: 'unallocated',
      header: t('settlement.payments.columns.unallocated'),
      meta: { type: 'number', label: t('settlement.payments.columns.unallocated'), width: '120px' },
      cell: ({ row }) =>
        row.original.status === 'POSTED' && (toGrosze(row.original.unallocated) ?? 0n) > 0n ? (
          <NumberCell>{formatMoney(row.original.unallocated)}</NumberCell>
        ) : (
          <NumberCell className='text-muted-foreground'>—</NumberCell>
        ),
    }),
    col.accessor(r => r.createdByEmail, {
      id: 'author',
      header: t('settlement.payments.columns.author'),
      meta: { label: t('settlement.payments.columns.author'), width: '150px', mobile: 'hidden' },
      cell: info => <WrapCell className='break-all'>{info.getValue()}</WrapCell>,
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => <ActionsCell actions={[{ label: t('settlement.payments.open'), icon: Eye, onSelect: () => open(row.original) }]} />,
    }),
  ]);

  const day = (iso: string) => formatDate(iso);
  const registerName = (id: string) => registers.data?.find(r => r.id === id)?.code ?? id;
  const activeFilters: ActiveFilter[] = [
    ...(search.from ? [{ id: 'from', label: `${t('settlement.payments.filters.from')}: ${day(search.from)}`, onRemove: () => change({ from: undefined }) }] : []),
    ...(search.to ? [{ id: 'to', label: `${t('settlement.payments.filters.to')}: ${day(search.to)}`, onRemove: () => change({ to: undefined }) }] : []),
    ...(search.direction ? [{ id: 'direction', label: `${t('settlement.payments.filters.direction')}: ${t(`settlement.direction.${search.direction}`)}`, onRemove: () => change({ direction: undefined }) }] : []),
    ...(search.method ? [{ id: 'method', label: `${t('settlement.payments.filters.method')}: ${t(`settlement.method.${search.method}`)}`, onRemove: () => change({ method: undefined }) }] : []),
    ...(search.registerId ? [{ id: 'register', label: `${t('settlement.payments.filters.register')}: ${registerName(search.registerId)}`, onRemove: () => change({ registerId: undefined }) }] : []),
    ...(search.status ? [{ id: 'status', label: `${t('settlement.payments.filters.status')}: ${t(`settlement.recordStatus.${search.status}`)}`, onRemove: () => change({ status: undefined }) }] : []),
    ...(search.counterpartyId
      ? [{ id: 'counterparty', label: `${t('settlement.payments.filters.counterparty')}: ${counterparty.data?.name ?? t('settlement.payments.filters.counterpartyChosen')}`, onRemove: () => change({ counterpartyId: undefined }) }]
      : []),
    ...(search.unallocatedOnly ? [{ id: 'unallocated', label: t('settlement.payments.filters.unallocatedOnly'), onRemove: () => change({ unallocatedOnly: undefined }) }] : []),
  ];

  return (
    <>
      <ListPage<PaymentSummary>
        header={{
          title: t('settlement.payments.title'),
          count: query.isLoading || query.isError ? undefined : formatNumber(total),
          subtitle: t('settlement.payments.subtitle'),
          actions: (
            <>
              {canOperate ? (
                <>
                  <Button type='button' onClick={() => setDialog('IN')}>
                    <Plus aria-hidden />
                    {t('settlement.payments.newIn')}
                  </Button>
                  <Button type='button' variant='outline' onClick={() => setDialog('OUT')}>
                    <Plus aria-hidden />
                    {t('settlement.payments.newOut')}
                  </Button>
                </>
              ) : null}
              <Button type='button' variant='outline' onClick={() => void exportCsv()} disabled={exporting}>
                <Download aria-hidden />
                {t('settlement.payments.csv')}
              </Button>
            </>
          ),
        }}
        filters={{
          search: { value: search.q ?? '', onChange: value => change({ q: value.trim() || undefined }), placeholder: t('settlement.payments.searchPlaceholder') },
          filters: (
            <>
              <FacetMenu
                label={t('settlement.payments.filters.direction')}
                icon={CircleDot}
                value={search.direction ?? ''}
                allLabel={t('settlement.payments.filters.directionAll')}
                options={DIRECTIONS.map(d => ({ value: d, label: t(`settlement.direction.${d}`) }))}
                onValueChange={next => change({ direction: (next || undefined) as PaymentDirection | undefined })}
              />
              <FacetMenu
                label={t('settlement.payments.filters.method')}
                icon={Wallet}
                value={search.method ?? ''}
                allLabel={t('settlement.payments.filters.methodAll')}
                options={METHODS.map(m => ({ value: m, label: t(`settlement.method.${m}`) }))}
                onValueChange={next => change({ method: (next || undefined) as PaymentMethodKind | undefined })}
              />
              {(registers.data?.length ?? 0) > 0 ? (
                <FacetMenu
                  label={t('settlement.payments.filters.register')}
                  icon={Landmark}
                  value={search.registerId ?? ''}
                  allLabel={t('settlement.payments.filters.registerAll')}
                  options={(registers.data ?? []).map(r => ({ value: r.id, label: `${r.code} · ${r.name}` }))}
                  onValueChange={next => change({ registerId: next || undefined })}
                />
              ) : null}
              <FacetMenu
                label={t('settlement.payments.filters.status')}
                icon={ReceiptText}
                value={search.status ?? ''}
                allLabel={t('settlement.payments.filters.statusAll')}
                options={STATUSES.map(s => ({ value: s, label: t(`settlement.recordStatus.${s}`) }))}
                onValueChange={next => change({ status: (next || undefined) as PaymentRecordStatus | undefined })}
              />
              <div className='w-52'>
                <CounterpartyPicker
                  value={search.counterpartyId ?? null}
                  onChange={c => change({ counterpartyId: c?.id })}
                  clearable
                  placeholder={t('settlement.payments.filters.counterparty')}
                  aria-label={t('settlement.payments.filters.counterparty')}
                />
              </div>
              <DatePicker
                mode='single'
                value={search.from ? fromIsoDay(search.from) : undefined}
                onChange={d => change({ from: d ? toIsoDay(d) : undefined })}
                placeholder={t('settlement.payments.filters.from')}
                disabledDays={search.to ? { after: fromIsoDay(search.to) } : undefined}
                aria-label={t('settlement.payments.filters.from')}
                className='w-40'
              />
              <DatePicker
                mode='single'
                value={search.to ? fromIsoDay(search.to) : undefined}
                onChange={d => change({ to: d ? toIsoDay(d) : undefined })}
                placeholder={t('settlement.payments.filters.to')}
                disabledDays={search.from ? { before: fromIsoDay(search.from) } : undefined}
                aria-label={t('settlement.payments.filters.to')}
                className='w-40'
              />
              <label className='type-body flex items-center gap-2 whitespace-nowrap'>
                <Switch
                  checked={search.unallocatedOnly === true}
                  onCheckedChange={checked => change({ unallocatedOnly: checked ? true : undefined })}
                  aria-label={t('settlement.payments.filters.unallocatedOnly')}
                />
                {t('settlement.payments.filters.unallocatedOnly')}
              </label>
            </>
          ),
          activeFilters,
          onClearAll: clearAll,
          resultCount: filtered ? total : undefined,
        }}
        table={{
          label: t('settlement.payments.tableLabel'),
          columns,
          data: rows,
          getRowId: r => r.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          onRowClick: open,
          empty: filtered ? (
            <EmptyState
              size='inline'
              icon={FileSearch}
              title={t('settlement.payments.filteredEmpty')}
              actions={
                <Button variant='outline' onClick={clearAll}>
                  {t('settlement.payments.clearFilters')}
                </Button>
              }
            />
          ) : (
            <EmptyState size='inline' icon={Wallet} title={t('settlement.payments.empty.title')} description={t('settlement.payments.empty.description')} />
          ),
        }}
        pagination={total > JOURNAL_PAGE_SIZE ? { page, pageSize: JOURNAL_PAGE_SIZE, total, onPageChange: next => onSearchChange(compact({ ...search, page: next > 1 ? next : undefined })), type: 'simple' } : undefined}
      />
      <PaymentDialog open={dialog !== null} onOpenChange={next => !next && setDialog(null)} direction={dialog ?? 'IN'} />
    </>
  );
}
