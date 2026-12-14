import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Archive, ArchiveRestore, Eye, Pencil, Plus, UserSearch, Users } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import {
  useArchiveCounterparty,
  useCounterpartiesQuery,
  useRestoreCounterparty,
  type CounterpartyKind,
  type CounterpartyView,
} from '@/api/trade';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, MonoCell, NumberCell, StatusCell } from '@/components/data/DataTableCells';
import { FacetFilter, FacetMenu } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { toast } from '@/components/overlays/toast';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../../warehouse/shared/columns';
import { KindChips, WrapCell } from '../trade-cells';
import { useTradeError } from '../trade-errors';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

export const COUNTERPARTIES_PAGE_SIZE = 20;
const col = createColumnHelper<CounterpartyView>();

/** SCR-T01 Kontrahenci: search by name or NIP, filter customer / supplier, archived rows on demand. */
export function CounterpartiesScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { canManageCounterparties, canSeePrices } = useTradeAccess();
  const archive = useArchiveCounterparty();
  const restore = useRestoreCounterparty();
  const toError = useTradeError();
  const [search, setSearch] = React.useState('');
  const [kind, setKind] = React.useState<CounterpartyKind | ''>('');
  const [showArchived, setShowArchived] = React.useState(false);
  const [page, setPage] = React.useState(1);

  const query = useCounterpartiesQuery({
    q: search,
    kind,
    status: showArchived ? 'ALL' : 'ACTIVE',
    page: page - 1,
    size: COUNTERPARTIES_PAGE_SIZE,
  });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;

  const open = (c: CounterpartyView) => void navigate({ to: TRADE_PATHS.counterparty(c.id) });
  const change = (c: CounterpartyView, action: 'archive' | 'restore') =>
    (action === 'archive' ? archive : restore).mutate(c.id, {
      onSuccess: () => toast.success(t(`trade.counterparties.${action}.done`, { name: c.name })),
      onError: error =>
        toast.error(toError(error).title, { description: toError(error).description }),
    });

  const columns: DataTableColumn<CounterpartyView>[] = staticColumns([
    col.accessor('name', {
      header: t('trade.counterparties.columns.name'),
      meta: { label: t('trade.counterparties.columns.name'), mobile: 'title' },
      cell: info => (
        <WrapCell secondary={[info.row.original.city, info.row.original.country !== 'PL' ? info.row.original.country : null].filter(Boolean).join(', ')}>
          {info.getValue()}
        </WrapCell>
      ),
    }),
    col.accessor('nip', {
      header: t('trade.counterparties.columns.nip'),
      meta: { type: 'mono', label: t('trade.counterparties.columns.nip'), width: '120px', mobile: 'subtitle' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.display({
      id: 'kind',
      header: t('trade.counterparties.columns.kind'),
      meta: { label: t('trade.counterparties.columns.kind'), width: '150px' },
      cell: ({ row }) => (
        <KindChips isCustomer={row.original.isCustomer} isSupplier={row.original.isSupplier} />
      ),
    }),
    col.accessor('paymentTermDays', {
      header: t('trade.counterparties.columns.terms'),
      meta: { type: 'number', label: t('trade.counterparties.columns.terms'), width: '90px' },
      cell: info => (
        <NumberCell>{t('trade.counterparties.days', { count: info.getValue() })}</NumberCell>
      ),
    }),
    // `discountPct` is a trade-price key: absent for a pure warehouse operator, who gets no column.
    ...(canSeePrices
      ? [
          col.accessor('discountPct', {
            header: t('trade.counterparties.columns.discount'),
            meta: { type: 'number', label: t('trade.counterparties.columns.discount'), width: '90px' },
            cell: info => (
              <NumberCell>
                {info.getValue() == null ? null : `${formatNumber(info.getValue())} %`}
              </NumberCell>
            ),
          }),
        ]
      : []),
    col.accessor('status', {
      header: t('trade.counterparties.columns.status'),
      meta: { type: 'status', label: t('trade.counterparties.columns.status'), width: '110px', mobile: 'trailing' },
      cell: info => (
        <StatusCell>
          <StatusChip
            tone={info.getValue() === 'ACTIVE' ? 'success' : 'neutral'}
            label={t(`trade.counterparties.status.${info.getValue()}`)}
          />
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => {
        const c = row.original;
        return (
          <ActionsCell
            actions={[
              { label: t('trade.counterparties.actions.open'), icon: Eye, onSelect: () => open(c) },
              ...(canManageCounterparties
                ? [
                    {
                      label: t('trade.counterparties.actions.edit'),
                      icon: Pencil,
                      onSelect: () =>
                        void navigate({ to: TRADE_PATHS.counterparty(c.id), search: { edit: true } }),
                    },
                    c.status === 'ARCHIVED'
                      ? {
                          label: t('trade.counterparties.actions.restore'),
                          icon: ArchiveRestore,
                          separated: true,
                          onSelect: () => change(c, 'restore'),
                        }
                      : {
                          label: t('trade.counterparties.actions.archive'),
                          icon: Archive,
                          destructive: true,
                          separated: true,
                          onSelect: () => change(c, 'archive'),
                        },
                  ]
                : []),
            ]}
          />
        );
      },
    }),
  ]);

  const activeFilters: ActiveFilter[] = [
    ...(kind
      ? [
          {
            id: 'kind',
            label: `${t('trade.counterparties.filters.kind')}: ${t(`trade.kind.${kind}`)}`,
            onRemove: () => setKind(''),
          },
        ]
      : []),
    ...(showArchived
      ? [
          {
            id: 'archived',
            label: t('trade.counterparties.filters.archivedChip'),
            onRemove: () => setShowArchived(false),
          },
        ]
      : []),
  ];
  const hasFilters = activeFilters.length > 0 || search.trim().length > 0;
  const clearAll = () => {
    setSearch('');
    setKind('');
    setShowArchived(false);
    setPage(1);
  };

  return (
    <ListPage<CounterpartyView>
      header={{
        title: t('trade.counterparties.title'),
        count: query.isLoading || query.isError ? undefined : formatNumber(total),
        subtitle: t('trade.counterparties.subtitle'),
        actions: canManageCounterparties ? (
          <Button onClick={() => void navigate({ to: TRADE_PATHS.newCounterparty })}>
            <Plus aria-hidden />
            {t('trade.counterparties.add')}
          </Button>
        ) : undefined,
      }}
      filters={{
        search: {
          value: search,
          onChange: value => {
            setSearch(value);
            setPage(1);
          },
          placeholder: t('trade.counterparties.filters.search'),
        },
        filters: (
          <>
            <FacetMenu
              label={t('trade.counterparties.filters.kind')}
              icon={Users}
              value={kind}
              allLabel={t('trade.counterparties.filters.kindAll')}
              options={[
                { value: 'CUSTOMER', label: t('trade.kind.CUSTOMER') },
                { value: 'SUPPLIER', label: t('trade.kind.SUPPLIER') },
              ]}
              onValueChange={next => {
                setKind(next as CounterpartyKind | '');
                setPage(1);
              }}
            />
            <FacetFilter
              icon={Archive}
              label={t('trade.counterparties.filters.status')}
              options={[{ value: 'archived', label: t('trade.counterparties.filters.archivedOption') }]}
              selected={showArchived ? ['archived'] : []}
              onChange={next => {
                setShowArchived(next.length > 0);
                setPage(1);
              }}
            />
          </>
        ),
        activeFilters,
        onClearAll: clearAll,
        resultCount: hasFilters ? total : undefined,
      }}
      table={{
        label: t('trade.counterparties.tableLabel'),
        columns,
        data: rows,
        getRowId: c => c.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        empty: hasFilters ? (
          <EmptyState
            size='inline'
            icon={UserSearch}
            title={t('trade.counterparties.filteredEmpty')}
            actions={
              <Button variant='outline' onClick={clearAll}>
                {t('trade.counterparties.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState
            size='inline'
            icon={Users}
            title={t('trade.counterparties.empty.title')}
            description={t('trade.counterparties.empty.description')}
            actions={
              canManageCounterparties ? (
                <Button onClick={() => void navigate({ to: TRADE_PATHS.newCounterparty })}>
                  <Plus aria-hidden />
                  {t('trade.counterparties.empty.add')}
                </Button>
              ) : undefined
            }
          />
        ),
      }}
      pagination={
        total > COUNTERPARTIES_PAGE_SIZE
          ? { page, pageSize: COUNTERPARTIES_PAGE_SIZE, total, onPageChange: setPage, type: 'simple' }
          : undefined
      }
    />
  );
}
