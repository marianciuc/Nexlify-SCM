import { Link } from '@tanstack/react-router';
import { createColumnHelper, type VisibilityState } from '@tanstack/react-table';
import {
  Bell,
  Boxes,
  ChevronDown,
  ChevronUp,
  Layers,
  PackagePlus,
  PackageSearch,
  TriangleAlert,
  Warehouse,
} from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useStockLevelsQuery, type StockLevel } from '@/api/warehouse';
import type { DataTableColumn } from '@/components/data/data-table-types';
import { ActionsCell, NumberCell, StatusCell, TextCell } from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetFilter } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { FilterBar } from '@/components/data/FilterBar';
import { FilterButton } from '@/components/data/FilterButton';
import { EmptyState } from '@/components/feedback/EmptyState';
import { Money } from '@/components/money/Money';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { StatusChip } from '@/components/status/StatusChip';
import { Button } from '@/components/ui/button';
import { buttonVariants } from '@/components/ui/button-variants';
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { useCan } from '@/lib/access';
import { formatDate, formatNumber } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { useDocTypeAccess } from '../documents/doc-meta';
import { staticColumns } from '../shared/columns';
import { LIST_PAGE_SIZE, usePagedRows } from '../shared/use-paged-rows';


import { FirstRunSteps } from './FirstRunSteps';
import { StockLevelDialog } from './StockLevelDialog';

const available = (s: StockLevel) => s.onHand - s.reserved - s.blocked;
const isLow = (s: StockLevel) => available(s) < s.reorderPoint;
const num = (value: number | null) => (value === null ? '—' : formatNumber(value));

/** One page of rows is rendered; the endpoint is unpaged, so the list is paged here (search and filters run over all rows). */
export const STOCK_PAGE_SIZE = LIST_PAGE_SIZE;

const col = createColumnHelper<StockLevel>();

/** SCR-302 Stany magazynowe (84 SCR-302.01–.05, DLG-302). */
export function StockScreen() {
  const { t } = useTranslation();
  const query = useStockLevelsQuery();
  const reorderDialog = useUrlDialog('DLG-302');
  const canManage = useCan('product.manage');
  const canReceive = useDocTypeAccess()('PZ');
  const [search, setSearch] = React.useState('');
  const [warehouse, setWarehouse] = React.useState<string>('all');
  const [lowOnly, setLowOnly] = React.useState(false);
  const [expanded, setExpanded] = React.useState<Set<string>>(() => new Set());
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  // 💰 stock value is available from the "Kolumny" menu (hidden in the Figma frame).
  const [visibility, setVisibility] = React.useState<VisibilityState>({ value: false, max: false, reorderQty: false });

  const rows = React.useMemo(() => query.data ?? [], [query.data]);
  const warehouses = React.useMemo(
    () => [...new Set(rows.map(r => r.warehouseCode))].sort(),
    [rows]
  );
  const lowCount = rows.filter(isLow).length;
  const needle = search.trim().toLowerCase();
  const filtered = rows.filter(
    r =>
      (warehouse === 'all' || r.warehouseCode === warehouse) &&
      (!lowOnly || isLow(r)) &&
      (!needle ||
        r.productName.toLowerCase().includes(needle) ||
        r.gtin.includes(needle) ||
        r.batches.some(b => b.batchNo.toLowerCase().includes(needle)))
  );
  const { pageRows, pagination } = usePagedRows(filtered, `${search}|${warehouse}|${lowOnly}`, STOCK_PAGE_SIZE);
  const selected = rows.find(r => r.id === selectedId) ?? null;

  const toggle = (id: string) =>
    setExpanded(prev => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  const openReorder = (id: string) => {
    setSelectedId(id);
    reorderDialog.openDialog();
  };

  const columns: DataTableColumn<StockLevel>[] = staticColumns([
    col.accessor('productName', {
      header: t('warehouse.stock.columns.product'),
      meta: { label: t('warehouse.stock.columns.product'), mobile: 'title' },
      cell: info => <TextCell title={info.getValue()}>{info.getValue()}</TextCell>,
    }),
    col.accessor('warehouseCode', {
      header: t('warehouse.stock.columns.warehouse'),
      meta: { label: t('warehouse.stock.columns.warehouse'), mobile: 'subtitle' },
    }),
    col.accessor('onHand', {
      header: t('warehouse.stock.columns.onHand'),
      meta: { type: 'number', label: t('warehouse.stock.columns.onHand') },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor('reserved', {
      header: t('warehouse.stock.columns.reserved'),
      meta: { type: 'number', label: t('warehouse.stock.columns.reserved') },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor('blocked', {
      header: t('warehouse.stock.columns.blocked'),
      meta: { type: 'number', label: t('warehouse.stock.columns.blocked') },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor(available, {
      id: 'available',
      header: t('warehouse.stock.columns.available'),
      meta: { type: 'number', label: t('warehouse.stock.columns.available'), mobile: 'trailing' },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor('inTransit', {
      header: t('warehouse.stock.columns.inTransit'),
      meta: { type: 'number', label: t('warehouse.stock.columns.inTransit') },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor('reorderPoint', {
      header: t('warehouse.stock.columns.reorderPoint'),
      meta: { type: 'number', label: t('warehouse.stock.columns.reorderPoint') },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor(row => row.max ?? null, {
      id: 'max',
      header: t('warehouse.stock.columns.max'),
      meta: { type: 'number', label: t('warehouse.stock.columns.max') },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor(row => row.reorderQty ?? null, {
      id: 'reorderQty',
      header: t('warehouse.stock.columns.reorderQty'),
      meta: { type: 'number', label: t('warehouse.stock.columns.reorderQty') },
      cell: info => <NumberCell>{num(info.getValue())}</NumberCell>,
    }),
    col.accessor('value', {
      header: t('warehouse.stock.columns.value'),
      meta: { type: 'number', label: t('warehouse.stock.columns.value') },
      cell: info => <Money amount={info.getValue()} />,
    }),
    col.display({
      id: 'state',
      header: t('warehouse.stock.columns.state'),
      meta: { type: 'status', label: t('warehouse.stock.columns.state') },
      cell: ({ row }) => (
        <StatusCell>
          {isLow(row.original) ? (
            <StatusChip tone='danger' icon={TriangleAlert} label={t('warehouse.stock.low')} />
          ) : (
            <StatusChip tone='success' label={t('warehouse.stock.ok')} />
          )}
        </StatusCell>
      ),
    }),
    col.display({
      id: 'actions',
      header: '',
      meta: { type: 'actions', width: '56px', mobile: 'hidden' },
      cell: ({ row }) => (
        <ActionsCell
          actions={[
            {
              label: expanded.has(row.original.id)
                ? t('warehouse.stock.hideBatches')
                : t('warehouse.stock.showBatches'),
              icon: expanded.has(row.original.id) ? ChevronUp : ChevronDown,
              onSelect: () => toggle(row.original.id),
            },
            ...(canManage
              ? [
                  {
                    label: t('warehouse.stock.setLevels'),
                    icon: Bell,
                    onSelect: () => openReorder(row.original.id),
                  },
                ]
              : []),
          ]}
        />
      ),
    }),
  ]);

  const activeFilters: ActiveFilter[] = [
    ...(warehouse !== 'all'
      ? [
          {
            id: 'warehouse',
            label: t('warehouse.stock.filters.warehouse', { value: warehouse }),
            onRemove: () => setWarehouse('all'),
          },
        ]
      : []),
    ...(lowOnly
      ? [
          {
            id: 'low',
            label: t('warehouse.stock.filters.lowOnly'),
            onRemove: () => setLowOnly(false),
          },
        ]
      : []),
  ];
  const hasFilters = activeFilters.length > 0 || needle.length > 0;
  const clearAll = () => {
    setWarehouse('all');
    setLowOnly(false);
    setSearch('');
  };

  return (
    <>
      <ListPage<StockLevel>
        header={{
          title: t('warehouse.stock.title'),
          count: query.isLoading || query.isError ? undefined : formatNumber(filtered.length),
          subtitle: t('warehouse.stock.subtitle'),
          actions: (
            <>
              {/* SCR-303 Partie has no sidebar item of its own (Figma: „Stany i partie”). */}
              <Link
                to='/supplier/inventory/batches'
                className={buttonVariants({ variant: 'outline' })}
              >
                <Layers aria-hidden />
                {t('warehouse.batches.title')}
              </Link>
              {canReceive ? (
                <Link
                  to='/supplier/inventory/documents/new'
                  search={{ type: 'PZ' }}
                  className={buttonVariants({ variant: 'default' })}
                >
                  <PackagePlus aria-hidden />
                  {t('warehouse.stock.receive')}
                </Link>
              ) : null}
            </>
          ),
        }}
        above={<FirstRunSteps />}
        pagination={pagination}
        table={{
          label: t('warehouse.stock.tableLabel'),
          columns,
          data: pageRows,
          getRowId: r => r.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          columnVisibility: visibility,
          onColumnVisibilityChange: setVisibility,
          onRowClick: r => toggle(r.id),
          renderSubRow: row =>
            expanded.has(row.original.id) ? <BatchList stock={row.original} /> : null,
          empty: hasFilters ? (
            <EmptyState
              size='inline'
              icon={PackageSearch}
              title={t('warehouse.stock.filteredEmpty')}
              actions={
                <Button variant='outline' onClick={clearAll}>
                  {t('warehouse.stock.clearFilters')}
                </Button>
              }
            />
          ) : (
            <EmptyState
              size='inline'
              icon={Boxes}
              title={t('warehouse.stock.empty.title')}
              description={t('warehouse.stock.empty.description')}
              actions={
                canReceive ? (
                  <Link
                    to='/supplier/inventory/documents/new'
                    search={{ type: 'PZ' }}
                    className={buttonVariants({ variant: 'default' })}
                  >
                    {t('warehouse.stock.receive')}
                  </Link>
                ) : undefined
              }
            />
          ),
          toolbar: table => (
            <FilterBar
              search={{
                value: search,
                onChange: setSearch,
                placeholder: t('warehouse.stock.filters.search'),
              }}
              filters={
                <>
                  <DropdownMenu>
                    <DropdownMenuTrigger asChild>
                      <FilterButton
                        icon={Warehouse}
                        label={t('warehouse.stock.filters.warehouse', {
                          value: warehouse === 'all' ? t('warehouse.stock.filters.all') : warehouse,
                        })}
                        selectedCount={warehouse === 'all' ? 0 : 1}
                      />
                    </DropdownMenuTrigger>
                    <DropdownMenuContent align='start'>
                      <DropdownMenuRadioGroup value={warehouse} onValueChange={setWarehouse}>
                        <DropdownMenuRadioItem value='all'>
                          {t('warehouse.stock.filters.all')}
                        </DropdownMenuRadioItem>
                        <DropdownMenuSeparator />
                        {warehouses.map(code => (
                          <DropdownMenuRadioItem key={code} value={code}>
                            {code}
                          </DropdownMenuRadioItem>
                        ))}
                      </DropdownMenuRadioGroup>
                    </DropdownMenuContent>
                  </DropdownMenu>
                  <FacetFilter
                    icon={TriangleAlert}
                    label={t('warehouse.stock.filters.lowOnly')}
                    options={[
                      {
                        value: 'low',
                        label: t('warehouse.stock.filters.lowOnlyOption', { count: lowCount }),
                      },
                    ]}
                    selected={lowOnly ? ['low'] : []}
                    onChange={next => setLowOnly(next.length > 0)}
                  />
                </>
              }
              trailing={<DataTableColumnsMenu table={table} />}
              activeFilters={activeFilters}
              onClearAll={clearAll}
              resultCount={hasFilters ? filtered.length : undefined}
            />
          ),
        }}
      />
      <StockLevelDialog
        stock={selected}
        open={reorderDialog.open && Boolean(selected)}
        onOpenChange={reorderDialog.onOpenChange}
      />
    </>
  );
}

/** SCR-302.01 expanded row: batches of the stock row; SCR-302.02 batch → SCR-304 (later batch). */
function BatchList({ stock }: { stock: StockLevel }) {
  const { t } = useTranslation();
  return (
    <div className='flex flex-col gap-2'>
      <p className='type-caption-strong text-muted-foreground'>
        {t('warehouse.stock.batches.title', { count: stock.batches.length })}
      </p>
      <ul className='grid gap-x-6 gap-y-1 sm:grid-cols-2 xl:grid-cols-3'>
        {stock.batches.map(b => (
          <li key={b.batchNo} className='flex flex-wrap items-baseline gap-x-2'>
            <Link
              to='/supplier/inventory/batches/$batchId'
              params={{ batchId: b.batchNo }}
              className='type-mono-strong text-primary hover:underline'
            >
              {b.batchNo}
            </Link>
            <span className='type-caption text-muted-foreground'>
              {t('warehouse.stock.batches.line', {
                date: formatDate(b.expiresAt),
                location: b.location,
                qty: formatNumber(b.onHand),
              })}
              {b.blocked > 0
                ? ` · ${t('warehouse.stock.batches.blocked', { qty: formatNumber(b.blocked) })}`
                : ''}
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}
