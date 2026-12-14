import { useNavigate } from '@tanstack/react-router';
import { createColumnHelper } from '@tanstack/react-table';
import { Plus, Tags } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { usePriceListsQuery, type PriceListRow } from '@/api/trade';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { NumberCell, StatusCell } from '@/components/data/DataTableCells';
import { FacetFilter } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { formatDate, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../../warehouse/shared/columns';
import { WrapCell } from '../trade-cells';
import { TRADE_PATHS, useTradeAccess } from '../TradeAccess';

import { NEW_PRICE_LIST } from './PriceListScreen';

const PAGE_SIZE = 20;
const col = createColumnHelper<PriceListRow>();

/** SCR-T04 Cenniki: the trade price lists of the company (tiers per product are on SCR-T05). */
export function PriceListsScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const { canManageSales } = useTradeAccess();
  const [search, setSearch] = React.useState('');
  const [showArchived, setShowArchived] = React.useState(false);
  const [page, setPage] = React.useState(1);
  const query = usePriceListsQuery({
    q: search,
    status: showArchived ? 'ALL' : 'ACTIVE',
    page: page - 1,
    size: PAGE_SIZE,
  });
  const rows = React.useMemo(() => query.data?.content ?? [], [query.data]);
  const total = query.data?.totalElements ?? 0;
  const open = (row: PriceListRow) => void navigate({ to: TRADE_PATHS.priceList(row.id) });
  const create = () => void navigate({ to: TRADE_PATHS.priceList(NEW_PRICE_LIST) });

  const period = (row: PriceListRow) =>
    row.validFrom || row.validTo
      ? `${row.validFrom ? formatDate(row.validFrom) : '…'} – ${row.validTo ? formatDate(row.validTo) : '…'}`
      : t('trade.pricing.list.noPeriod');

  const columns: DataTableColumn<PriceListRow>[] = staticColumns([
    col.accessor('name', {
      header: t('trade.pricing.list.columns.name'),
      meta: { label: t('trade.pricing.list.columns.name'), mobile: 'title' },
      cell: info => <WrapCell>{info.getValue()}</WrapCell>,
    }),
    col.display({
      id: 'period',
      header: t('trade.pricing.list.columns.period'),
      meta: { label: t('trade.pricing.list.columns.period'), width: '220px', mobile: 'subtitle' },
      cell: ({ row }) => <span className='type-mono whitespace-nowrap'>{period(row.original)}</span>,
    }),
    col.accessor('itemCount', {
      header: t('trade.pricing.list.columns.items'),
      meta: { type: 'number', label: t('trade.pricing.list.columns.items'), width: '110px' },
      cell: info => <NumberCell>{formatNumber(info.getValue())}</NumberCell>,
    }),
    col.accessor('active', {
      header: t('trade.pricing.list.columns.status'),
      meta: { type: 'status', label: t('trade.pricing.list.columns.status'), width: '120px', mobile: 'trailing' },
      cell: info => (
        <StatusCell>
          <StatusChip
            tone={info.getValue() ? 'success' : 'neutral'}
            label={t(`trade.pricing.status.${info.getValue() ? 'ACTIVE' : 'ARCHIVED'}`)}
          />
        </StatusCell>
      ),
    }),
  ]);

  const activeFilters: ActiveFilter[] = showArchived
    ? [{ id: 'archived', label: t('trade.pricing.list.archivedChip'), onRemove: () => setShowArchived(false) }]
    : [];
  const hasFilters = activeFilters.length > 0 || search.trim().length > 0;
  const clearAll = () => {
    setSearch('');
    setShowArchived(false);
    setPage(1);
  };

  return (
    <ListPage<PriceListRow>
      header={{
        title: t('trade.pricing.list.title'),
        count: query.isLoading || query.isError ? undefined : formatNumber(total),
        subtitle: t('trade.pricing.list.subtitle'),
        actions: canManageSales ? (
          <Button onClick={create}>
            <Plus aria-hidden />
            {t('trade.pricing.list.add')}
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
          placeholder: t('trade.pricing.list.search'),
        },
        filters: (
          <FacetFilter
            icon={Tags}
            label={t('trade.pricing.list.status')}
            options={[{ value: 'archived', label: t('trade.pricing.list.archivedOption') }]}
            selected={showArchived ? ['archived'] : []}
            onChange={next => {
              setShowArchived(next.length > 0);
              setPage(1);
            }}
          />
        ),
        activeFilters,
        onClearAll: clearAll,
        resultCount: hasFilters ? total : undefined,
      }}
      table={{
        label: t('trade.pricing.list.tableLabel'),
        columns,
        data: rows,
        getRowId: r => r.id,
        loading: query.isLoading,
        error: query.isError ? { onRetry: () => void query.refetch() } : null,
        onRowClick: open,
        empty: hasFilters ? (
          <EmptyState
            size='inline'
            icon={Tags}
            title={t('trade.pricing.list.filteredEmpty')}
            actions={
              <Button variant='outline' onClick={clearAll}>
                {t('trade.pricing.list.clearFilters')}
              </Button>
            }
          />
        ) : (
          <EmptyState
            size='inline'
            icon={Tags}
            title={t('trade.pricing.list.empty.title')}
            description={t('trade.pricing.list.empty.description')}
            actions={
              canManageSales ? (
                <Button onClick={create}>
                  <Plus aria-hidden />
                  {t('trade.pricing.list.empty.add')}
                </Button>
              ) : undefined
            }
          />
        ),
      }}
      pagination={
        total > PAGE_SIZE ? { page, pageSize: PAGE_SIZE, total, onPageChange: setPage, type: 'simple' } : undefined
      }
    />
  );
}
