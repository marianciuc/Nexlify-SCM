import { Link, useNavigate } from '@tanstack/react-router';
import { createColumnHelper, type VisibilityState } from '@tanstack/react-table';
import { AlarmClock, CircleDot, Lock, PackageSearch, Route, Warehouse } from 'lucide-react';
import * as React from 'react';
import { useTranslation } from 'react-i18next';

import { useBatchesQuery, type Batch } from '@/api/warehouse/batches';
import type { DataTableColumn } from '@/components/data/data-table-types';
import {
  ActionsCell,
  MonoCell,
  NumberCell,
  StatusCell,
  TextCell,
} from '@/components/data/DataTableCells';
import { DataTableColumnsMenu } from '@/components/data/DataTableColumnsMenu';
import { FacetMenu } from '@/components/data/FacetMenu';
import type { ActiveFilter } from '@/components/data/FilterBar';
import { FilterBar } from '@/components/data/FilterBar';
import { EmptyState } from '@/components/feedback/EmptyState';
import { useUrlDialog } from '@/components/overlays/useUrlDialog';
import { Button } from '@/components/ui/button';
import { formatDate, formatMoney, formatQuantity } from '@/lib/format';
import { ListPage } from '@/patterns/ListPage';

import { staticColumns } from '../shared/columns';
import { usePagedRows } from '../shared/use-paged-rows';

import {
  batchListStatus,
  BatchStatusChip,
  daysToExpiry,
  EXPIRY_WARNING_DAYS,
  useCanSuperviseBatches,
  type BatchListStatus,
} from './batch-model';
import { BlockBatchDialog } from './BlockBatchDialog';

const col = createColumnHelper<Batch>();
const STATUSES: BatchListStatus[] = ['ACTIVE', 'EXPIRING', 'BLOCKED', 'CONSUMED'];

/** SCR-303 Partie (84 SCR-303.01 wiersz → SCR-304, .02 Zablokuj → DLG-303, .03 filtr „Kończy się termin”). */
export function BatchesScreen() {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const query = useBatchesQuery();
  const blockDialog = useUrlDialog('DLG-303');
  const canSupervise = useCanSuperviseBatches();
  const [search, setSearch] = React.useState('');
  const [warehouse, setWarehouse] = React.useState('');
  const [expiring, setExpiring] = React.useState('');
  const [status, setStatus] = React.useState('');
  const [selectedId, setSelectedId] = React.useState<string | null>(null);
  // The warehouse column is not in the Figma frame — available from „Kolumny”.
  const [visibility, setVisibility] = React.useState<VisibilityState>({ warehouseCode: false });

  const rows = React.useMemo(() => query.data ?? [], [query.data]);
  const warehouses = React.useMemo(
    () => [...new Set(rows.map(b => b.warehouseCode))].sort(),
    [rows]
  );
  const needle = search.trim().toLowerCase();
  const filtered = rows.filter(b => {
    const days = daysToExpiry(b);
    return (
      (!warehouse || b.warehouseCode === warehouse) &&
      (!status || batchListStatus(b) === status) &&
      (!expiring || (b.onHand > 0 && days !== null && days <= EXPIRY_WARNING_DAYS)) &&
      (!needle ||
        b.batchNo.toLowerCase().includes(needle) ||
        b.productName.toLowerCase().includes(needle) ||
        b.receiptNo.toLowerCase().includes(needle))
    );
  });
  const { pageRows, pagination } = usePagedRows(filtered, `${search}|${warehouse}|${expiring}|${status}`);
  const selected = rows.find(b => b.id === selectedId) ?? null;

  const openTrace = (batch: Batch) =>
    void navigate({ to: '/supplier/inventory/batches/$batchId', params: { batchId: batch.id } });
  const openBlock = (batch: Batch) => {
    setSelectedId(batch.id);
    blockDialog.openDialog();
  };

  const columns: DataTableColumn<Batch>[] = staticColumns([
    col.accessor('batchNo', {
      header: t('warehouse.batches.columns.batch'),
      meta: { label: t('warehouse.batches.columns.batch'), width: '120px', mobile: 'title' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('productName', {
      header: t('warehouse.batches.columns.product'),
      meta: { label: t('warehouse.batches.columns.product'), mobile: 'subtitle' },
      cell: info => <TextCell>{info.getValue()}</TextCell>,
    }),
    col.accessor('warehouseCode', {
      header: t('warehouse.batches.columns.warehouse'),
      meta: { label: t('warehouse.batches.columns.warehouse'), width: '100px' },
      cell: info => <MonoCell>{info.getValue()}</MonoCell>,
    }),
    col.accessor('receiptNo', {
      header: t('warehouse.batches.columns.receipt'),
      meta: { label: t('warehouse.batches.columns.receipt'), width: '200px' },
      cell: info => (
        <Link
          to='/supplier/inventory/documents/$docId'
          params={{ docId: info.getValue() }}
          onClick={e => e.stopPropagation()}
          className='type-mono block truncate text-foreground hover:text-primary hover:underline'
        >
          {info.getValue()}
        </Link>
      ),
    }),
    col.accessor('expiresAt', {
      header: t('warehouse.batches.columns.expires'),
      meta: { label: t('warehouse.batches.columns.expires'), width: '120px' },
      cell: info => <TextCell>{info.getValue() ? formatDate(info.getValue()) : '—'}</TextCell>,
    }),
    col.accessor('onHand', {
      header: t('warehouse.batches.columns.onHand'),
      meta: {
        type: 'number',
        label: t('warehouse.batches.columns.onHand'),
        width: '110px',
        mobile: 'trailing',
      },
      cell: info => <NumberCell>{formatQuantity(info.getValue())}</NumberCell>,
    }),
    col.accessor('unitCost', {
      header: t('warehouse.batches.columns.unitCost'),
      meta: { type: 'number', label: t('warehouse.batches.columns.unitCost'), width: '110px' },
      cell: info => <NumberCell>{formatMoney(info.getValue())}</NumberCell>,
    }),
    col.display({
      id: 'status',
      header: t('warehouse.batches.columns.status'),
      meta: { type: 'status', label: t('warehouse.batches.columns.status'), width: '170px' },
      cell: ({ row }) => (
        <StatusCell>
          <BatchStatusChip batch={row.original} />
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
              label: t('warehouse.batches.actions.trace'),
              icon: Route,
              onSelect: () => openTrace(row.original),
            },
            ...(canSupervise && row.original.onHand > 0
              ? [
                  {
                    label: t('warehouse.batches.actions.block'),
                    icon: Lock,
                    onSelect: () => openBlock(row.original),
                  },
                ]
              : []),
          ]}
        />
      ),
    }),
  ]);

  const activeFilters: ActiveFilter[] = [
    ...(warehouse
      ? [
          {
            id: 'warehouse',
            label: t('warehouse.batches.filters.warehouseChip', { value: warehouse }),
            onRemove: () => setWarehouse(''),
          },
        ]
      : []),
    ...(expiring
      ? [
          {
            id: 'expiring',
            label: t('warehouse.batches.filters.expiring', { days: EXPIRY_WARNING_DAYS }),
            onRemove: () => setExpiring(''),
          },
        ]
      : []),
    ...(status
      ? [
          {
            id: 'status',
            label: t('warehouse.batches.filters.statusChip', {
              value: t(`status.batch.${status}`),
            }),
            onRemove: () => setStatus(''),
          },
        ]
      : []),
  ];
  const hasFilters = activeFilters.length > 0 || needle.length > 0;
  const clearAll = () => {
    setWarehouse('');
    setExpiring('');
    setStatus('');
    setSearch('');
  };

  return (
    <>
      <ListPage<Batch>
        header={{
          title: t('warehouse.batches.title'),
          subtitle: t('warehouse.batches.subtitle'),
        }}
        pagination={pagination}
        table={{
          label: t('warehouse.batches.tableLabel'),
          columns,
          data: pageRows,
          getRowId: b => b.id,
          loading: query.isLoading,
          error: query.isError ? { onRetry: () => void query.refetch() } : null,
          columnVisibility: visibility,
          onColumnVisibilityChange: setVisibility,
          onRowClick: openTrace,
          empty: (
            <EmptyState
              size='inline'
              icon={PackageSearch}
              title={t('warehouse.batches.empty')}
              actions={
                hasFilters ? (
                  <Button variant='outline' onClick={clearAll}>
                    {t('warehouse.batches.filters.clear')}
                  </Button>
                ) : undefined
              }
            />
          ),
          toolbar: table => (
            <FilterBar
              search={{
                value: search,
                onChange: setSearch,
                placeholder: t('warehouse.batches.filters.search'),
              }}
              filters={
                <>
                  <FacetMenu
                    icon={Warehouse}
                    label={t('warehouse.batches.filters.warehouse')}
                    allLabel={t('warehouse.batches.filters.all')}
                    options={warehouses.map(code => ({ value: code, label: code }))}
                    value={warehouse}
                    onValueChange={setWarehouse}
                  />
                  <FacetMenu
                    icon={AlarmClock}
                    label={t('warehouse.batches.filters.expiry')}
                    allLabel={t('warehouse.batches.filters.anyExpiry')}
                    options={[
                      {
                        value: 'soon',
                        label: t('warehouse.batches.filters.expiringOption', {
                          days: EXPIRY_WARNING_DAYS,
                        }),
                      },
                    ]}
                    renderTriggerLabel={option =>
                      option
                        ? t('warehouse.batches.filters.expiring', { days: EXPIRY_WARNING_DAYS })
                        : t('warehouse.batches.filters.expiry')
                    }
                    value={expiring}
                    onValueChange={setExpiring}
                  />
                  <FacetMenu
                    icon={CircleDot}
                    label={t('warehouse.batches.filters.status')}
                    allLabel={t('warehouse.batches.filters.all')}
                    options={STATUSES.map(code => ({
                      value: code,
                      label: t(`status.batch.${code}`),
                    }))}
                    value={status}
                    onValueChange={setStatus}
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
      <BlockBatchDialog
        batch={selected}
        open={blockDialog.open && Boolean(selected)}
        onOpenChange={blockDialog.onOpenChange}
      />
    </>
  );
}
